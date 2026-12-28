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
 select jsonb_build_object('version',1,'uuid','10000000-0000-4000-8000-000000000cc1',
 'brand','Archive SQL QA','material','PLA','color_name','Black','color_hex',123,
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
create function pg_temp.new_print() returns jsonb language sql as $$
 select jsonb_build_array((pg_temp.log_item('USD')->0) || jsonb_build_object(
 'uuid','20000000-0000-4000-8000-000000000cc2','payload',
 (pg_temp.log_item('USD')->0->'payload') || jsonb_build_object('uuid','20000000-0000-4000-8000-000000000cc2'))); $$;
select pg_temp.assert_true(not has_column_privilege('authenticated','public.inventory_spools','archived_at','UPDATE'),'archive uses owned RPC only');
insert into auth.users(id) values('00000000-0000-4000-8000-000000000cc1');
set local role authenticated;
select set_config('request.jwt.claims','{"sub":"00000000-0000-4000-8000-000000000cc1","role":"authenticated"}',true);
select set_config('request.jwt.claim.sub','00000000-0000-4000-8000-000000000cc1',true);
select pg_temp.assert_true(pg_temp.send(1,pg_temp.spool('USD'),pg_temp.log_item('USD'))->>'status'='applied','legacy client creates active roll');
select pg_temp.assert_true((select archived_at is null from public.inventory_spools where owner_id=auth.uid()),'legacy defaults to active');
select pg_temp.assert_true(pg_temp.send(2,pg_temp.spool('USD')||jsonb_build_object('archived_at',123),'[]')->>'status'='applied','archive saves without deleting');
select pg_temp.assert_true((select archived_at=123 and current_weight=900 and deleted_at is null and currency_code='USD' from public.inventory_spools where owner_id=auth.uid()),'archive preserves stock and currency');
select pg_temp.assert_true((select count(*)=1 and bool_and(deleted_at is null and price_per_print=2 and currency_code='USD') from public.inventory_usage_logs where owner_id=auth.uid()),'archive preserves history');
select pg_temp.assert_true(pg_temp.send(3,pg_temp.spool(),'[]')->>'status'='applied','older client nonfinancial write succeeds');
select pg_temp.assert_true((select archived_at=123 from public.inventory_spools where owner_id=auth.uid()),'missing archive metadata cannot restore');
reset role;
create temp table archive_before as select
 (select to_jsonb(s) from public.inventory_spools s where owner_id='00000000-0000-4000-8000-000000000cc1') spool,
 (select count(*) from spool_private.inventory_upload_receipts) receipts;
set local role authenticated;
select pg_temp.expect_error($q$select pg_temp.send(4,pg_temp.spool(),pg_temp.new_print())$q$,'old client cannot print from archive');
select pg_temp.expect_error($q$select pg_temp.send(5,pg_temp.spool('USD')||jsonb_build_object('archived_at',123),pg_temp.new_print())$q$,'new client cannot print from archive');
select pg_temp.expect_error($q$select pg_temp.send(6,pg_temp.spool('USD')||jsonb_build_object('archived_at',-1),'[]')$q$,'negative timestamp rejected');
reset role;
select pg_temp.assert_true((select to_jsonb(s)=(select spool from archive_before) from public.inventory_spools s where owner_id='00000000-0000-4000-8000-000000000cc1'),'failed archive operations do not alter roll');
select pg_temp.assert_true((select count(*)=(select receipts from archive_before) from spool_private.inventory_upload_receipts),'failed operations do not write receipts');
set local role authenticated;
select pg_temp.assert_true(pg_temp.send(7,pg_temp.spool('USD')||jsonb_build_object('archived_at',123,'current_weight',950),pg_temp.log_item('USD',50,1))->>'status'='applied','existing history correction allowed while archived');
select pg_temp.assert_true((select archived_at=123 and current_weight=950 from public.inventory_spools where owner_id=auth.uid()),'history edit leaves archive intact');
select pg_temp.assert_true(public.get_inventory_snapshot(auth.uid(),'10000000-0000-4000-8000-000000000cc1')->'spool'->>'archived_at'='123','snapshot includes archive for pull and recovery');
select pg_temp.assert_true(pg_temp.send(8,pg_temp.spool('USD')||jsonb_build_object('archived_at',null),'[]')->>'status'='applied','explicit null restores inventory');
select pg_temp.assert_true((select archived_at is null and deleted_at is null from public.inventory_spools where owner_id=auth.uid()),'restore is distinct from resurrection');
select pg_temp.assert_true(pg_temp.send(9,pg_temp.spool('USD'),pg_temp.new_print())->>'status'='applied','new print works after restore');
select pg_temp.assert_true((select count(*)=2 from public.inventory_usage_logs where owner_id=auth.uid() and deleted_at is null),'existing history retained after restore and new print');
rollback;
select 'PASS: archive, restore, preserved stock/history, legacy clients and new-print guards; all fixtures rolled back' as result;
