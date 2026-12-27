-- Run as postgres after currency_snapshots. All fixtures are rolled back.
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
 select jsonb_build_object('version',1,'uuid','10000000-0000-4000-8000-000000000cc1',
 'brand','Currency SQL QA','material','PLA','color_name','Black','color_hex',123,
 'total_weight',1000,'current_weight',900,'temp_nozzle',200,'temp_bed',60,'note','QA',
 'price',price_value,'timestamp',123,'dry_baseline_weight',null,'dry_baseline_tare_grams',null,
 'last_weighed_tare_grams',null,'last_dried_at',null) ||
 case when code is null then '{}'::jsonb else jsonb_build_object('currency_code',code) end; $$;
create function pg_temp.log_item(code text default null,grams double precision default 100,cost double precision default 2,operation text default 'upsert') returns jsonb language sql as $$
 select jsonb_build_array(jsonb_build_object('uuid','20000000-0000-4000-8000-000000000cc1','operation',operation,
 'payload',jsonb_build_object('version',1,'uuid','20000000-0000-4000-8000-000000000cc1',
 'spool_uuid','10000000-0000-4000-8000-000000000cc1','title','Currency print',
 'grams_used',grams,'timestamp',123,'is_failure',0,'price_per_print',cost) ||
 case when code is null then '{}'::jsonb else jsonb_build_object('currency_code',code) end)); $$;
create function pg_temp.revision() returns bigint language sql as $$
 select coalesce((select revision from public.inventory_spools where owner_id=auth.uid()
 and uuid='10000000-0000-4000-8000-000000000cc1'),0); $$;
create function pg_temp.send(n integer,spool jsonb,logs jsonb) returns jsonb language sql as $$
 select public.upload_inventory_batch(auth.uid(),('30000000-0000-4000-8000-'||lpad(n::text,12,'0'))::uuid,
 '10000000-0000-4000-8000-000000000cc1',pg_temp.revision(),spool,false,logs); $$;
insert into auth.users(id) values('00000000-0000-4000-8000-000000000cc1');
set local role authenticated;
select set_config('request.jwt.claims','{"sub":"00000000-0000-4000-8000-000000000cc1","role":"authenticated"}',true);
select set_config('request.jwt.claim.sub','00000000-0000-4000-8000-000000000cc1',true);
select pg_temp.assert_true(pg_temp.send(1,pg_temp.spool(),pg_temp.log_item())->>'status'='applied','legacy creation works');
select pg_temp.assert_true((select currency_code is null from public.inventory_spools where owner_id=auth.uid()),'legacy purchase currency stays unknown');
select pg_temp.assert_true((select currency_code is null from public.inventory_usage_logs where owner_id=auth.uid()),'legacy print currency stays unknown');
select pg_temp.assert_true(pg_temp.send(2,pg_temp.spool('USD'),pg_temp.log_item('USD'))->>'status'='applied','known currency saved');
select pg_temp.assert_true(pg_temp.send(3,pg_temp.spool(),pg_temp.log_item())->>'status'='applied','older client nonfinancial write works');
select pg_temp.assert_true((select currency_code='USD' from public.inventory_spools where owner_id=auth.uid()),'older client preserves purchase currency');
select pg_temp.assert_true((select currency_code='USD' from public.inventory_usage_logs where owner_id=auth.uid()),'older client preserves print currency');
reset role;
create temp table currency_before as select
 (select to_jsonb(s) from public.inventory_spools s where owner_id='00000000-0000-4000-8000-000000000cc1') spool,
 (select to_jsonb(l) from public.inventory_usage_logs l where owner_id='00000000-0000-4000-8000-000000000cc1') log,
 (select count(*) from spool_private.inventory_upload_receipts) receipts;
set local role authenticated;
select pg_temp.expect_error($q$select pg_temp.send(4,pg_temp.spool(null,999),pg_temp.log_item())$q$,'legacy purchase repricing blocked');
select pg_temp.expect_error($q$select pg_temp.send(5,pg_temp.spool(),pg_temp.log_item(null,50,99))$q$,'legacy print repricing blocked');
select pg_temp.expect_error($q$select pg_temp.send(6,pg_temp.spool('USD'),pg_temp.log_item('EUR'))$q$,'print currency immutable');
select pg_temp.expect_error($q$select pg_temp.send(7,pg_temp.spool('usd'),pg_temp.log_item('USD'))$q$,'invalid currency rejected');
reset role;
select pg_temp.assert_true((select to_jsonb(s)=(select spool from currency_before) from public.inventory_spools s where owner_id='00000000-0000-4000-8000-000000000cc1'),'failed batch leaves purchase unchanged');
select pg_temp.assert_true((select to_jsonb(l)=(select log from currency_before) from public.inventory_usage_logs l where owner_id='00000000-0000-4000-8000-000000000cc1'),'failed batch leaves print unchanged');
select pg_temp.assert_true((select count(*)=(select receipts from currency_before) from spool_private.inventory_upload_receipts),'failed batch leaves receipts unchanged');
set local role authenticated;
select pg_temp.assert_true(pg_temp.send(8,pg_temp.spool('INR',2000),pg_temp.log_item('USD',50,1))->>'status'='applied','new client corrects purchase and edits print at its original rate');
select pg_temp.assert_true((select currency_code='INR' and price=2000 from public.inventory_spools where owner_id=auth.uid()),'purchase corrected explicitly');
select pg_temp.assert_true((select currency_code='USD' and price_per_print=1 from public.inventory_usage_logs where owner_id=auth.uid()),'print retains original currency');
select pg_temp.assert_true(pg_temp.send(9,pg_temp.spool(null,2000),pg_temp.log_item(null,100,99,'delete'))->>'status'='applied','older client can delete');
select pg_temp.assert_true((select currency_code='USD' and price_per_print=1 and grams_used=50 and deleted_at is not null from public.inventory_usage_logs where owner_id=auth.uid()),'delete preserves saved money');
rollback;
select 'PASS: currencies, legacy writes, atomic rejection and tombstone money; all fixtures rolled back' as result;
