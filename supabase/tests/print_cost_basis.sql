-- Run as postgres after archive_rolls. All fixtures are rolled back.
begin;
set local lock_timeout = '5s';
set local statement_timeout = '30s';
create function pg_temp.assert_true(ok boolean,label text) returns void language plpgsql as $$
begin if ok is distinct from true then raise exception 'FAIL: %',label; end if; end; $$;
create function pg_temp.expect_error(statement text,label text) returns void language plpgsql as $$
begin
    begin execute statement;
    exception when others then
        if sqlstate in ('22023','23514') then return; end if;
        raise exception 'FAIL: %: % %',label,sqlstate,sqlerrm;
    end;
    raise exception 'FAIL: % unexpectedly succeeded',label;
end; $$;
create function pg_temp.spool(code text default null,price_value double precision default 20) returns jsonb language sql as $$
 select jsonb_build_object('version',1,'uuid','10000000-0000-4000-8000-000000000dd1',
 'brand','Cost basis SQL QA','material','PLA','color_name','Black','color_hex',123,
 'total_weight',1000,'current_weight',900,'temp_nozzle',200,'temp_bed',60,'note','QA',
 'price',price_value,'timestamp',123,'dry_baseline_weight',null,'dry_baseline_tare_grams',null,
 'last_weighed_tare_grams',null,'last_dried_at',null) ||
 case when code is null then '{}'::jsonb else jsonb_build_object('currency_code',code) end; $$;
create function pg_temp.log_item(code text default null,grams double precision default 100,cost double precision default 2,operation text default 'upsert') returns jsonb language sql as $$
 select jsonb_build_array(jsonb_build_object('uuid','20000000-0000-4000-8000-000000000dd1','operation',operation,
 'payload',jsonb_build_object('version',1,'uuid','20000000-0000-4000-8000-000000000dd1',
 'spool_uuid','10000000-0000-4000-8000-000000000dd1','title','Currency print',
 'grams_used',grams,'timestamp',123,'is_failure',0,'price_per_print',cost) ||
 case when code is null then '{}'::jsonb else jsonb_build_object('currency_code',code) end)); $$;
create function pg_temp.revision() returns bigint language sql as $$
 select coalesce((select revision from public.inventory_spools where owner_id=auth.uid()
 and uuid='10000000-0000-4000-8000-000000000dd1'),0); $$;
create function pg_temp.send(n integer,spool jsonb,logs jsonb) returns jsonb language sql as $$
 select public.upload_inventory_batch(auth.uid(),('30000000-0000-4000-8000-'||lpad(n::text,12,'0'))::uuid,
 '10000000-0000-4000-8000-000000000dd1',pg_temp.revision(),spool,false,logs); $$;
create function pg_temp.priced_log(grams double precision default 100,cost double precision default 2) returns jsonb language sql as $$
 select jsonb_set(pg_temp.log_item('USD',grams,cost),'{0,payload}',
    (pg_temp.log_item('USD',grams,cost)->0->'payload') ||
    jsonb_build_object('price_known',1,'cost_basis_amount','20.0','cost_basis_grams','1000.0')); $$;
insert into auth.users(id) values('00000000-0000-4000-8000-000000000dd1');
set local role authenticated;
select set_config('request.jwt.claims','{"sub":"00000000-0000-4000-8000-000000000dd1","role":"authenticated"}',true);
select set_config('request.jwt.claim.sub','00000000-0000-4000-8000-000000000dd1',true);
select pg_temp.assert_true(pg_temp.send(1,pg_temp.spool('USD')||'{"price_known":1}',pg_temp.priced_log())->>'status'='applied','new roll and print save decimal basis');
select pg_temp.assert_true((select price_known and cost_basis_amount='20.0' and cost_basis_grams='1000.0' from public.inventory_usage_logs where owner_id=auth.uid()),'basis persisted');
select pg_temp.assert_true(pg_temp.send(2,pg_temp.spool('INR',30)||'{"price_known":true}',pg_temp.priced_log(50.5,1.01))->>'status'='applied','purchase/currency correction does not alter old rate');
select pg_temp.assert_true((select price_per_print=1.01 and currency_code='USD' and cost_basis_amount='20.0' from public.inventory_usage_logs where owner_id=auth.uid()),'saved rate and currency retained');
select pg_temp.expect_error($q$select pg_temp.send(3,pg_temp.spool('INR',30)||'{"price_known":true}',jsonb_set(pg_temp.priced_log(),'{0,payload,cost_basis_amount}','"30.0"'))$q$,'basis immutable');
select pg_temp.expect_error($q$select pg_temp.send(4,pg_temp.spool('INR',30)||'{"price_known":true}',jsonb_set(pg_temp.priced_log(),'{0,payload,cost_basis_grams}','null'))$q$,'partial basis rejected');
select pg_temp.expect_error($q$select pg_temp.send(5,pg_temp.spool('INR',30)||'{"price_known":true}',pg_temp.log_item('USD',20,0.4))$q$,'old writer financial edits rejected');
select pg_temp.assert_true(pg_temp.send(6,pg_temp.spool('INR',30),pg_temp.log_item('USD',50.5,1.01))->>'status'='applied','legacy metadata edit preserves saved fields');
select pg_temp.assert_true((select price_known and cost_basis_amount='20.0' from public.inventory_usage_logs where owner_id=auth.uid()),'metadata not erased');
select pg_temp.expect_error($q$select pg_temp.send(7,pg_temp.spool('INR',30)||'{"price_known":false}','[]')$q$,'unknown cannot have positive amount');
select pg_temp.expect_error($q$select pg_temp.send(8,pg_temp.spool('INR',30),jsonb_set(pg_temp.priced_log(50.5,99),'{0,payload,price_per_print}','99'))$q$,'forged cost rejected');
select pg_temp.assert_true(public.get_inventory_snapshot(auth.uid(),'10000000-0000-4000-8000-000000000dd1')->'logs'->0->>'cost_basis_amount'='20.0','snapshot carries basis for pull/recovery');
-- Explicit free and unknown purchases are different; changing the roll never reprices history.
select pg_temp.assert_true(pg_temp.send(9,pg_temp.spool('INR',0)||'{"price_known":true}','[]')->>'status'='applied','explicit free purchase');
select pg_temp.assert_true((select price=0 and price_known from public.inventory_spools where owner_id=auth.uid()),'free state retained');
select pg_temp.assert_true(pg_temp.send(10,pg_temp.spool('INR',0)||'{"price_known":false}','[]')->>'status'='applied','unknown purchase');
select pg_temp.assert_true((select price=0 and not price_known from public.inventory_spools where owner_id=auth.uid()),'unknown state retained');
select pg_temp.assert_true(pg_temp.send(11,pg_temp.spool('INR',0),pg_temp.log_item('USD',999,999,'delete'))->>'status'='applied','legacy deletion preserves original money and basis');
select pg_temp.assert_true((select price_per_print=1.01 and grams_used=50.5 and cost_basis_amount='20.0' and deleted_at is not null from public.inventory_usage_logs where owner_id=auth.uid()),'tombstone preserves cost');
create function pg_temp.extra_log(suffix text,known boolean,basis text default null) returns jsonb language sql as $$
 select jsonb_build_array((pg_temp.log_item('INR',10,0)->0) || jsonb_build_object(
 'uuid',('20000000-0000-4000-8000-000000000'||suffix),
 'payload',(pg_temp.log_item('INR',10,0)->0->'payload') ||
 jsonb_build_object('uuid',('20000000-0000-4000-8000-000000000'||suffix),'price_known',known,
    'cost_basis_amount',basis,'cost_basis_grams',case when basis is null then null else '1000.0' end))); $$;
select pg_temp.assert_true(pg_temp.send(12,pg_temp.spool('INR',0)||'{"price_known":false}',pg_temp.extra_log('dd2',false))->>'status'='applied','unknown print stays unknown');
select pg_temp.assert_true(pg_temp.send(13,pg_temp.spool('INR',0)||'{"price_known":true}',pg_temp.extra_log('dd3',true,'0.0'))->>'status'='applied','free print has explicit zero basis');
select pg_temp.assert_true((select not price_known and cost_basis_amount is null from public.inventory_usage_logs where owner_id=auth.uid() and uuid='20000000-0000-4000-8000-000000000dd2'),'unknown log is not labeled free');
select pg_temp.assert_true((select price_known and cost_basis_amount='0.0' from public.inventory_usage_logs where owner_id=auth.uid() and uuid='20000000-0000-4000-8000-000000000dd3'),'free log state retained');
reset role;
select pg_temp.assert_true(spool_private.valid_cost_basis(null,null),'missing legacy basis accepted');
select pg_temp.assert_true(not spool_private.valid_cost_basis('20',null),'partial basis denied');
select pg_temp.assert_true(not spool_private.valid_cost_basis('1','0'),'zero denominator denied');
select pg_temp.assert_true(not spool_private.valid_cost_basis('NaN','1'),'nonfinite denied');
select pg_temp.assert_true(not spool_private.valid_cost_basis(repeat('1',65),'1'),'oversized parser input denied');
rollback;
select 'PASS: permanent basis, free/unknown, legacy writes and atomic rejection; fixtures rolled back' as result;
