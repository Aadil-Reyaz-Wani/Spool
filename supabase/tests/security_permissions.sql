-- Run as postgres. Probes and fixtures are rolled back; no user data is changed.
begin;
set local lock_timeout = '5s';
set local statement_timeout = '30s';

do $$
declare
    signature text;
    fn regprocedure;
    helper regprocedure := to_regprocedure('public.rls_auto_enable()');
begin
    foreach signature in array array[
        'public.delete_spool_account(uuid)',
        'public.get_inventory_snapshot(uuid,uuid)',
        'public.pull_inventory(uuid,bigint)',
        'public.upload_inventory_batch(uuid,uuid,uuid,bigint,jsonb,boolean,jsonb)'
    ] loop
        fn := signature::regprocedure;
        if has_function_privilege('anon', fn, 'execute') or
            not has_function_privilege('authenticated', fn, 'execute') then
            raise exception 'FAIL: unintended app RPC grants on %', signature;
        end if;
        if exists (select 1 from pg_proc where oid = fn and
            (not prosecdef or not ('search_path=""' = any(proconfig)))) then
            raise exception 'FAIL: app RPC privilege/search_path changed on %', signature;
        end if;
    end loop;

    if helper is not null then
        if has_function_privilege('anon', helper, 'execute') or
            has_function_privilege('authenticated', helper, 'execute') or
            exists (select 1 from pg_proc p,
                lateral aclexplode(coalesce(p.proacl, acldefault('f', p.proowner))) acl
                where p.oid = helper and acl.grantee = 0 and acl.privilege_type = 'EXECUTE') then
            raise exception 'FAIL: internal RLS helper still grants client/PUBLIC execution';
        end if;
        if not exists (select 1 from pg_event_trigger where evtfoid = helper and evtenabled = 'O') then
            raise exception 'FAIL: internal RLS event trigger is not enabled';
        end if;
        -- Prove revoking EXECUTE did not prevent the internal event trigger from firing.
        create table public.spool_security_rls_probe (id integer);
        if not (select relrowsecurity from pg_class
            where oid = 'public.spool_security_rls_probe'::regclass) then
            raise exception 'FAIL: automatic RLS protection stopped working';
        end if;
    end if;
end;
$$;

rollback;
select 'PASS: app RPC grants and internal RLS protection; all probes rolled back' as result;
