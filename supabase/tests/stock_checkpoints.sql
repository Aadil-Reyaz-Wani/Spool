-- Run as postgres against a Supabase database after the inventory migration.
-- All fixtures and changes roll back, including the temporary auth users.
begin;
set local lock_timeout = '5s';
set local statement_timeout = '30s';

create function pg_temp.assert_true(ok boolean, label text) returns void
language plpgsql as $$
begin
    if ok is distinct from true then raise exception 'FAIL: %', label; end if;
end;
$$;
create function pg_temp.expect_error(statement text, expected_state text, label text) returns void
language plpgsql as $$
begin
    begin
        execute statement;
    exception when others then
        if sqlstate = expected_state then return; end if;
        raise exception 'FAIL: % (expected %, got %: %)', label, expected_state, sqlstate, sqlerrm;
    end;
    raise exception 'FAIL: % (statement unexpectedly succeeded)', label;
end;
$$;

create function pg_temp.spool_snapshot(weight double precision default 900) returns jsonb
language sql as $$ select jsonb_build_object('version',1,'uuid','10000000-0000-4000-8000-000000000001',
    'brand','Test','material','PLA','color_name','Black','color_hex',123,'total_weight',1000,'current_weight',weight,
    'temp_nozzle',200,'temp_bed',60,'note','Original','price',20,'timestamp',123,
    'dry_baseline_weight',null,'dry_baseline_tare_grams',null,'last_weighed_tare_grams',null,'last_dried_at',null); $$;
create function pg_temp.logs_snapshot(grams double precision default 100) returns jsonb
language sql as $$ select jsonb_build_array(jsonb_build_object('uuid','20000000-0000-4000-8000-000000000001','operation','upsert',
    'payload',jsonb_build_object('version',1,'uuid','20000000-0000-4000-8000-000000000001',
    'spool_uuid','10000000-0000-4000-8000-000000000001','title','Print','grams_used',grams,'timestamp',123,'is_failure',0,'price_per_print',2))); $$;
create function pg_temp.send(batch text, revision bigint, weight double precision default 900, logs jsonb default pg_temp.logs_snapshot(), deleted boolean default false) returns jsonb
language sql as $$ select public.upload_inventory_batch(auth.uid(), batch::uuid,
    '10000000-0000-4000-8000-000000000001', revision, pg_temp.spool_snapshot(weight), deleted, logs); $$;
insert into auth.users (id) values ('00000000-0000-4000-8000-0000000000a1'), ('00000000-0000-4000-8000-0000000000b1');
set local role authenticated;
select set_config('request.jwt.claim.sub', '00000000-0000-4000-8000-0000000000a1', true);
-- Explicit false distinguishes prints after a reading from legacy history.
select pg_temp.assert_true(pg_temp.send('30000000-0000-4000-8000-000000000001',0,900,
    jsonb_set(pg_temp.logs_snapshot(),'{0,payload,stock_covered}','false'))->>'status' = 'applied', 'uncovered upload applies');
select pg_temp.assert_true((select stock_covered is false from public.inventory_usage_logs), 'false survives upload');
select pg_temp.assert_true(pg_temp.send('30000000-0000-4000-8000-000000000002',
    (select revision from public.inventory_spools),850,
    jsonb_set(pg_temp.logs_snapshot(),'{0,payload,stock_covered}','1'))->>'status' = 'applied', 'SQLite checkpoint applies');
select pg_temp.assert_true((select stock_covered is true from public.inventory_usage_logs), 'covered state persists');
select pg_temp.assert_true(pg_temp.send('30000000-0000-4000-8000-000000000003',
    (select revision from public.inventory_spools),850)->>'status' = 'applied', 'legacy pending upload remains compatible');
select pg_temp.assert_true((select stock_covered is true from public.inventory_usage_logs), 'missing metadata cannot clear checkpoint');
select pg_temp.assert_true(pg_temp.send('30000000-0000-4000-8000-000000000004',
    (select revision from public.inventory_spools),850,
    jsonb_set(pg_temp.logs_snapshot(),'{0,payload,stock_covered}','false'))->>'status' = 'applied', 'stale flag does not block retry');
select pg_temp.assert_true((select stock_covered is true from public.inventory_usage_logs), 'stale false cannot clear checkpoint');
select pg_temp.assert_true((public.pull_inventory(auth.uid(),0)->'snapshot'->'logs'->0->>'stock_covered')::boolean,
    'checkpoint is included in pulled aggregate');
select pg_temp.expect_error($q$select pg_temp.send('30000000-0000-4000-8000-000000000005',
    (select revision from public.inventory_spools),850,
    jsonb_set(pg_temp.logs_snapshot(),'{0,payload,stock_covered}','"invalid"'))$q$, '22023', 'invalid checkpoint rejected');
rollback;
