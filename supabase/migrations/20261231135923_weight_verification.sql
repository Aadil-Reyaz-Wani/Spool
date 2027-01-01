-- Additive upgrade. Do not infer measurements, rewrite old rows, or replay old requests.
begin;
alter table public.inventory_spools add column weight_verification text;

create function spool_private.valid_weight_verification(value text) returns boolean
language plpgsql immutable set search_path = '' as $$
declare
    record jsonb;
    measurement jsonb;
    field text;
    number numeric;
    gross numeric;
    tare numeric;
    net numeric;
begin
    if value is null then return true; end if;
    if octet_length(value) > 2048 then return false; end if;
    record := value::jsonb;
    if jsonb_typeof(record) is distinct from 'object' or
        record - array['kind','measurement'] <> '{}'::jsonb or
        record->>'kind' is null or record->>'kind' not in ('SINGLE','POOLED','UNCONFIRMED') then return false; end if;
    measurement := record->'measurement';
    if measurement is null or measurement = 'null'::jsonb then return true; end if;
    if jsonb_typeof(measurement) is distinct from 'object' or
        measurement - array['source','reason','at','previousGrams','netGrams','grossGrams','tareGrams'] <> '{}'::jsonb or
        measurement->>'source' is null or measurement->>'source' not in ('NET','SCALE_CUSTOM','SCALE_PRESET') or
        measurement->>'reason' is null or measurement->>'reason' not in ('INITIAL','CONFIRM','CORRECTION','WEIGH','DRIED') or
        jsonb_typeof(measurement->'at') is distinct from 'number' or
        (measurement->>'at') !~ '^[0-9]+$' or
        (measurement->>'at')::numeric > 9223372036854775807 then return false; end if;
    foreach field in array array['previousGrams','netGrams','grossGrams','tareGrams'] loop
        if measurement->>field is null then
            if field = 'netGrams' then return false; end if;
        else
            if jsonb_typeof(measurement->field) is distinct from 'number' then return false; end if;
            number := (measurement->>field)::numeric;
            if number < 0 or number > '1.7976931348623157e308'::numeric then return false; end if;
        end if;
    end loop;
    if measurement->>'source' = 'NET' then
        return measurement->>'grossGrams' is null and measurement->>'tareGrams' is null;
    end if;
    if measurement->>'grossGrams' is null or measurement->>'tareGrams' is null then return false; end if;
    gross := (measurement->>'grossGrams')::numeric;
    tare := (measurement->>'tareGrams')::numeric;
    net := (measurement->>'netGrams')::numeric;
    return gross >= tare and abs(gross-tare-net) <= greatest(1e-9::numeric,gross*1e-12::numeric);
exception when others then return false;
end; $$;
revoke all on function spool_private.valid_weight_verification(text) from public, anon, authenticated;
alter table public.inventory_spools add constraint spool_weight_verification_valid
    check (spool_private.valid_weight_verification(weight_verification));

create or replace function public.upload_inventory_batch(
    p_expected_owner uuid, p_batch_id uuid, p_spool_uuid uuid, p_base_revision bigint,
    p_spool jsonb, p_deleted boolean, p_logs jsonb
) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    owner uuid := auth.uid();
    fingerprint bytea;
    receipt spool_private.inventory_upload_receipts;
    current_spool public.inventory_spools;
    spool_value public.inventory_spools;
    log_value public.inventory_usage_logs;
    existing_log public.inventory_usage_logs;
    item jsonb;
    result jsonb;
    current_revision bigint;
begin
    if owner is null or owner is distinct from p_expected_owner then
        raise exception 'Authenticated account does not match upload owner' using errcode = '42501';
    end if;
    if p_batch_id is null or p_spool_uuid is null or p_base_revision is null or p_base_revision < 0
        or p_deleted is null or jsonb_typeof(p_spool) is distinct from 'object'
        or jsonb_typeof(p_logs) is distinct from 'array' then
        raise exception 'Invalid upload envelope' using errcode = '22023';
    end if;
    if octet_length(p_spool::text) + octet_length(p_logs::text) > 4194304 or jsonb_array_length(p_logs) > 10000 then
        raise exception 'Upload is too large' using errcode = '22023';
    end if;
    fingerprint := sha256(convert_to(jsonb_build_object('spool_uuid', p_spool_uuid, 'base_revision', p_base_revision,
        'spool', p_spool, 'deleted', p_deleted, 'logs', p_logs)::text, 'UTF8'));
    -- Serializes same-account first creation, receipts and concurrent spool batches, including absent rows.
    perform pg_advisory_xact_lock(hashtextextended(owner::text, 0));
    select * into receipt from spool_private.inventory_upload_receipts r where r.owner_id = owner and r.batch_id = p_batch_id;
    if found then
        if receipt.request_hash <> fingerprint then
            raise exception 'A batch ID cannot be reused for different content' using errcode = '22023';
        end if;
        return receipt.response;
    end if;
    if p_spool->>'version' is distinct from '1' or (p_spool->>'uuid')::uuid is distinct from p_spool_uuid
        or p_spool - array['version','uuid','brand','material','color_name','color_hex','total_weight','current_weight',
            'temp_nozzle','temp_bed','note','price','timestamp','dry_baseline_weight','dry_baseline_tare_grams',
            'last_weighed_tare_grams','last_dried_at','currency_code','archived_at','price_known','weight_verification'] <> '{}'::jsonb then
        raise exception 'Invalid spool snapshot' using errcode = '22023';
    end if;
    if exists (select 1 from jsonb_array_elements(p_logs) x group by x->>'uuid' having count(*) > 1) then
        raise exception 'Duplicate history UUID in upload' using errcode = '22023';
    end if;
    for item in select * from jsonb_array_elements(p_logs) loop
        if jsonb_typeof(item) is distinct from 'object' or item->>'operation' not in ('upsert','delete')
            or item->>'operation' is null or item->>'uuid' is null
            or item - array['uuid','operation','payload'] <> '{}'::jsonb
            or jsonb_typeof(item->'payload') is distinct from 'object'
            or item->'payload'->>'version' is distinct from '1'
            or (item->'payload'->>'uuid')::uuid is distinct from (item->>'uuid')::uuid
            or (item->'payload'->>'spool_uuid')::uuid is distinct from p_spool_uuid
            or (item->'payload') - array['version','uuid','spool_uuid','title','grams_used','timestamp','is_failure','price_per_print','stock_covered','currency_code','price_known','cost_basis_amount','cost_basis_grams'] <> '{}'::jsonb then
            raise exception 'Invalid history snapshot' using errcode = '22023';
        end if;
        select * into existing_log from public.inventory_usage_logs l where l.owner_id = owner and l.uuid = (item->>'uuid')::uuid;
        if found then
            if existing_log.spool_uuid <> p_spool_uuid then
                raise exception 'History UUID already belongs to another spool' using errcode = '23514';
            end if;
        end if;
    end loop;
    select * into current_spool from public.inventory_spools s where s.owner_id = owner and s.uuid = p_spool_uuid for update;
    current_revision := coalesce(current_spool.revision, 0);
    if current_revision <> p_base_revision or current_spool.deleted_at is not null then
        result := jsonb_build_object('status', 'conflict', 'batch_id', p_batch_id, 'spool_uuid', p_spool_uuid,
            'revision', current_revision, 'server', spool_private.inventory_snapshot(owner, p_spool_uuid));
    else
        -- A deleted history UUID cannot be recreated by a stale upload even if its parent is live.
        if exists (select 1 from jsonb_array_elements(p_logs) x join public.inventory_usage_logs l
            on l.owner_id = owner and l.uuid = (x->>'uuid')::uuid
            where l.deleted_at is not null and x->>'operation' = 'upsert') then
            result := jsonb_build_object('status', 'conflict', 'batch_id', p_batch_id, 'spool_uuid', p_spool_uuid,
                'revision', current_revision, 'server', spool_private.inventory_snapshot(owner, p_spool_uuid));
        else
            -- Missing metadata in a legacy snapshot must never relabel saved money.
            if current_spool.currency_code is not null and p_spool->>'currency_code' is null
                and ((p_spool->>'price')::double precision is distinct from current_spool.price
                    or (p_spool->>'total_weight')::double precision is distinct from current_spool.total_weight)
                and not p_deleted then
                raise exception 'Update the app before changing a currency-aware purchase' using errcode = '22023';
            end if;
            if p_spool->>'price_known' is not null and p_spool->>'price_known' not in ('0','1','false','true') then
                raise exception 'Invalid purchase price state' using errcode = '22023';
            end if;
            if current_spool.price_known is not null and p_spool->>'price_known' is null and not p_deleted
                and (p_spool->>'price')::double precision is distinct from current_spool.price then
                raise exception 'Update the app before changing a recorded purchase price state' using errcode = '22023';
            end if;
            spool_value := jsonb_populate_record(null::public.inventory_spools, p_spool ||
                jsonb_build_object('price_known', case when p_spool->>'price_known' is null then current_spool.price_known
                    else p_spool->>'price_known' in ('1','true') end));
            spool_value.currency_code := coalesce(spool_value.currency_code, current_spool.currency_code);
            -- Explicit NULL restores inventory. Missing metadata from an old client preserves archive.
            if not (p_spool ? 'archived_at') then
                spool_value.archived_at := current_spool.archived_at;
            end if;
            if not (p_spool ? 'weight_verification') then
                spool_value.weight_verification := current_spool.weight_verification;
                if spool_value.weight_verification is not null and
                    (spool_value.current_weight is distinct from current_spool.current_weight or
                     spool_value.total_weight is distinct from current_spool.total_weight or
                     spool_value.material is distinct from current_spool.material) then
                    -- Old writers cannot assert that changed stock still has the saved measurement.
                    spool_value.weight_verification := jsonb_set(spool_value.weight_verification::jsonb,
                        '{measurement}', 'null'::jsonb)::text;
                end if;
            end if;
            if not spool_private.valid_weight_verification(spool_value.weight_verification) then
                raise exception 'Invalid weight verification' using errcode = '22023';
            end if;
            -- Older clients still see the roll, but cannot add new consumption while it is archived.
            if current_spool.archived_at is not null and spool_value.archived_at is not null and exists (
                select 1 from jsonb_array_elements(p_logs) x
                where x->>'operation'='upsert' and not exists (
                    select 1 from public.inventory_usage_logs l
                    where l.owner_id=owner and l.uuid=(x->>'uuid')::uuid)) then
                raise exception 'Restore archived roll before logging a new print' using errcode = '22023';
            end if;
            insert into public.inventory_spools (owner_id, uuid, brand, material, color_name, color_hex, total_weight,
                current_weight, temp_nozzle, temp_bed, note, price, timestamp, dry_baseline_weight,
                dry_baseline_tare_grams, last_weighed_tare_grams, last_dried_at, currency_code, archived_at, price_known, weight_verification)
            values (owner, p_spool_uuid, spool_value.brand, spool_value.material, spool_value.color_name, spool_value.color_hex,
                spool_value.total_weight, spool_value.current_weight, spool_value.temp_nozzle, spool_value.temp_bed,
                spool_value.note, spool_value.price, spool_value.timestamp, spool_value.dry_baseline_weight,
                spool_value.dry_baseline_tare_grams, spool_value.last_weighed_tare_grams, spool_value.last_dried_at, spool_value.currency_code, spool_value.archived_at, spool_value.price_known, spool_value.weight_verification)
            on conflict (owner_id, uuid) do update set
                brand = excluded.brand, material = excluded.material, color_name = excluded.color_name, color_hex = excluded.color_hex,
                total_weight = excluded.total_weight, current_weight = excluded.current_weight, temp_nozzle = excluded.temp_nozzle,
                temp_bed = excluded.temp_bed, note = excluded.note, price = excluded.price, timestamp = excluded.timestamp,
                dry_baseline_weight = excluded.dry_baseline_weight, dry_baseline_tare_grams = excluded.dry_baseline_tare_grams,
                last_weighed_tare_grams = excluded.last_weighed_tare_grams, last_dried_at = excluded.last_dried_at,
                currency_code = excluded.currency_code, archived_at = excluded.archived_at, price_known = excluded.price_known,
                weight_verification = excluded.weight_verification;
            for item in select * from jsonb_array_elements(p_logs) loop
                select * into existing_log from public.inventory_usage_logs l where l.owner_id = owner and l.uuid = (item->>'uuid')::uuid;
                if found and existing_log.deleted_at is not null then continue; end if;
                -- SQLite snapshots use 0/1; Postgres snapshots use booleans. Accept only these representations.
                if item->'payload'->>'is_failure' not in ('0','1','false','true') or item->'payload'->>'is_failure' is null then
                    raise exception 'Invalid failure flag' using errcode = '22023';
                end if;
                if item->'payload' ? 'stock_covered' and item->'payload'->'stock_covered' <> 'null'::jsonb
                    and item->'payload'->>'stock_covered' not in ('0','1','false','true') then
                    raise exception 'Invalid stock checkpoint flag' using errcode = '22023';
                end if;
                if item->'payload'->>'price_known' is not null and item->'payload'->>'price_known' not in ('0','1','false','true') then
                    raise exception 'Invalid print price state' using errcode = '22023';
                end if;
                log_value := jsonb_populate_record(null::public.inventory_usage_logs, (item->'payload') ||
                    jsonb_build_object('price_known', case when item->'payload'->>'price_known' is null then null
                            else item->'payload'->>'price_known' in ('1','true') end, 'is_failure', item->'payload'->>'is_failure' in ('1','true'),
                        'stock_covered', case when item->'payload'->>'stock_covered' is null then null
                            else item->'payload'->>'stock_covered' in ('1','true') end));
                if existing_log.currency_code is not null then
                    if log_value.currency_code is not null and log_value.currency_code <> existing_log.currency_code then
                        raise exception 'Saved print currency cannot change' using errcode = '22023';
                    end if;
                    if item->>'operation' = 'upsert' and log_value.currency_code is null
                        and (log_value.price_per_print is distinct from existing_log.price_per_print
                            or log_value.grams_used is distinct from existing_log.grams_used) then
                        raise exception 'Update the app before changing a currency-aware print' using errcode = '22023';
                    end if;
                    log_value.currency_code := existing_log.currency_code;
                    if item->>'operation' = 'delete' then
                        log_value.price_per_print := existing_log.price_per_print;
                        log_value.grams_used := existing_log.grams_used;
                    end if;
                end if;
                -- Saved rate metadata is immutable, including after remote/legacy edits.
                if existing_log.uuid is not null then
                    if existing_log.price_known is not null then
                        if log_value.price_known is not null and log_value.price_known is distinct from existing_log.price_known then
                            raise exception 'Saved print price state cannot change' using errcode = '22023';
                        end if;
                        if item->>'operation' = 'upsert' and log_value.price_known is null
                            and (log_value.grams_used is distinct from existing_log.grams_used or
                                log_value.price_per_print is distinct from existing_log.price_per_print) then
                            raise exception 'Update the app before changing a recorded print price state' using errcode = '22023';
                        end if;
                        log_value.price_known := existing_log.price_known;
                    elsif log_value.price_known is not null then
                        raise exception 'Legacy print price state cannot be relabeled' using errcode = '22023';
                    end if;
                    if item->>'operation' = 'delete' then
                        log_value.grams_used := existing_log.grams_used;
                        log_value.price_per_print := existing_log.price_per_print;
                        log_value.cost_basis_amount := existing_log.cost_basis_amount;
                        log_value.cost_basis_grams := existing_log.cost_basis_grams;
                    elsif existing_log.cost_basis_amount is not null then
                        if log_value.cost_basis_amount is null and log_value.cost_basis_grams is null then
                            if log_value.grams_used is distinct from existing_log.grams_used or
                                log_value.price_per_print is distinct from existing_log.price_per_print then
                                raise exception 'Update the app before editing a print with a saved rate' using errcode = '22023';
                            end if;
                            log_value.cost_basis_amount := existing_log.cost_basis_amount;
                            log_value.cost_basis_grams := existing_log.cost_basis_grams;
                        elsif log_value.cost_basis_amount is distinct from existing_log.cost_basis_amount or
                            log_value.cost_basis_grams is distinct from existing_log.cost_basis_grams then
                            raise exception 'Saved print cost basis cannot change' using errcode = '22023';
                        end if;
                    elsif log_value.cost_basis_amount is not null then
                        -- Freeze only the existing effective rate; never reconstruct a lost purchase.
                        if not spool_private.valid_cost_basis(log_value.cost_basis_amount,log_value.cost_basis_grams) or
                            log_value.cost_basis_amount::numeric is distinct from existing_log.price_per_print::text::numeric or
                            log_value.cost_basis_grams::numeric is distinct from existing_log.grams_used::text::numeric then
                            raise exception 'Legacy effective rate does not match saved history' using errcode = '22023';
                        end if;
                    end if;
                end if;
                if not spool_private.valid_cost_basis(log_value.cost_basis_amount,log_value.cost_basis_grams) then
                    raise exception 'Invalid print cost basis' using errcode = '22023';
                end if;
                if log_value.cost_basis_amount is not null and item->>'operation' = 'upsert' then
                    -- JSON stores the canonical decimal basis as text. Compare the Double boundary with a tiny
                    -- relative tolerance because Kotlin rounds repeating division to 34 significant digits.
                    if abs(log_value.price_per_print - ((log_value.cost_basis_amount::numeric *
                        log_value.grams_used::text::numeric / log_value.cost_basis_grams::numeric)::double precision)) >
                        greatest(abs(log_value.price_per_print) * 1e-14, 1e-300) then
                        raise exception 'Print cost does not match its saved basis' using errcode = '22023';
                    end if;
                end if;
                insert into public.inventory_usage_logs (owner_id, uuid, spool_uuid, title, grams_used, timestamp, is_failure, price_per_print, stock_covered, currency_code, price_known, cost_basis_amount, cost_basis_grams)
                values (owner, log_value.uuid, p_spool_uuid, log_value.title, log_value.grams_used,
                    log_value.timestamp, log_value.is_failure, log_value.price_per_print, log_value.stock_covered, log_value.currency_code, log_value.price_known, log_value.cost_basis_amount, log_value.cost_basis_grams)
                on conflict (owner_id, uuid) do update set title = excluded.title, grams_used = excluded.grams_used,
                    timestamp = excluded.timestamp, is_failure = excluded.is_failure, price_per_print = excluded.price_per_print,
                    currency_code = excluded.currency_code, price_known = excluded.price_known,
                    cost_basis_amount = excluded.cost_basis_amount, cost_basis_grams = excluded.cost_basis_grams,
                    stock_covered = case when public.inventory_usage_logs.stock_covered is true then true
                        else coalesce(excluded.stock_covered, public.inventory_usage_logs.stock_covered) end;
                if item->>'operation' = 'delete' then
                    update public.inventory_usage_logs set deleted_at = clock_timestamp() where owner_id = owner and uuid = log_value.uuid;
                end if;
            end loop;
            if p_deleted then
                update public.inventory_spools set deleted_at = clock_timestamp() where owner_id = owner and uuid = p_spool_uuid;
            end if;
            select s.revision into current_revision from public.inventory_spools s where s.owner_id = owner and s.uuid = p_spool_uuid;
            result := jsonb_build_object('status', 'applied', 'batch_id', p_batch_id, 'spool_uuid', p_spool_uuid, 'revision', current_revision);
        end if;
    end if;
    insert into spool_private.inventory_upload_receipts values (owner, p_batch_id, fingerprint, result);
    return result;
end;
$$;
-- CREATE OR REPLACE preserves the existing RPC grants and security boundary.
commit;
