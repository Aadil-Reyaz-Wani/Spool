-- Rollback-only acceptance coverage. Test identities do not persist.
begin;
do $$
declare
    owner uuid := '96000000-0000-4000-8000-000000000001';
    id uuid := '96100000-0000-4000-8000-000000000001';
    record text := '{"kind":"SINGLE","measurement":{"source":"SCALE_CUSTOM","reason":"WEIGH","at":1234,"previousGrams":200,"netGrams":140,"grossGrams":280,"tareGrams":140}}';
    payload jsonb;
    result jsonb;
    revision bigint;
    before_record text;
    bad text;
begin
    insert into auth.users(id) values(owner);
    perform set_config('request.jwt.claim.sub',owner::text,true);
    perform set_config('request.jwt.claims',jsonb_build_object('sub',owner,'role','authenticated')::text,true);
    payload := jsonb_build_object('version',1,'uuid',id,'brand','WeightQA','material','PLA','color_name','Black',
        'color_hex',0,'total_weight',1000,'current_weight',140,'temp_nozzle',0,'temp_bed',0,'note','Original',
        'price',20,'timestamp',123,'dry_baseline_weight',null,'dry_baseline_tare_grams',null,
        'last_weighed_tare_grams',140,'last_dried_at',null,'weight_verification',record);
    result := public.upload_inventory_batch(owner,gen_random_uuid(),id,0,payload,false,'[]');
    if result->>'status' <> 'applied' then raise exception 'Measurement upload failed'; end if;
    revision := (result->>'revision')::bigint;
    select weight_verification into before_record from public.inventory_spools where owner_id=owner and uuid=id;
    if before_record is distinct from record then raise exception 'Measurement changed'; end if;
    if spool_private.inventory_snapshot(owner,id)->'spool'->>'weight_verification' is distinct from record then
        raise exception 'Snapshot lost measurement'; end if;
    -- A legacy unrelated edit preserves the saved evidence.
    payload := (payload - 'weight_verification') || '{"note":"Legacy note"}';
    result := public.upload_inventory_batch(owner,gen_random_uuid(),id,revision,payload,false,'[]');
    revision := (result->>'revision')::bigint;
    select weight_verification into before_record from public.inventory_spools where owner_id=owner and uuid=id;
    if before_record is distinct from record then raise exception 'Legacy note erased measurement'; end if;
    -- A legacy stock edit cannot falsely retain the measured-weight claim.
    payload := payload || '{"current_weight":130}';
    result := public.upload_inventory_batch(owner,gen_random_uuid(),id,revision,payload,false,'[]');
    select weight_verification into before_record from public.inventory_spools where owner_id=owner and uuid=id;
    if before_record::jsonb->'measurement' is distinct from 'null'::jsonb or before_record::jsonb->>'kind' <> 'SINGLE' then
        raise exception 'Legacy stock retained stale measurement'; end if;
    foreach bad in array array['{}','[]','null','not json', '{"kind":"ALIEN"}',
        '{"kind":"SINGLE","measurement":{"source":"NET","reason":"CONFIRM","at":-1,"netGrams":140}}',
        '{"kind":"SINGLE","measurement":{"source":"SCALE_CUSTOM","reason":"WEIGH","at":1,"netGrams":280,"grossGrams":280,"tareGrams":140}}'] loop
        if spool_private.valid_weight_verification(bad) then raise exception 'Accepted invalid evidence: %',bad; end if;
        begin
            perform public.upload_inventory_batch(owner,gen_random_uuid(),id,(result->>'revision')::bigint,
                payload || jsonb_build_object('weight_verification',bad),false,'[]');
            raise exception 'Invalid evidence upload accepted';
        exception when sqlstate '22023' or check_violation then null;
        end;
    end loop;
    if not spool_private.valid_weight_verification(null) or
       not spool_private.valid_weight_verification('{"kind":"POOLED"}') or
       not spool_private.valid_weight_verification('{"kind":"UNCONFIRMED"}') or
       not spool_private.valid_weight_verification(replace(record,'SCALE_CUSTOM','SCALE_PRESET')) then
        raise exception 'Rejected valid unknown, pooled or approximate state'; end if;
    if has_function_privilege('anon','spool_private.valid_weight_verification(text)','EXECUTE') or
       has_function_privilege('authenticated','spool_private.valid_weight_verification(text)','EXECUTE') then
        raise exception 'Private validator exposed'; end if;
end; $$;
rollback;
