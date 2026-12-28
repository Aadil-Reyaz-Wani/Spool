-- Supabase's internal event-trigger helper does not need client EXECUTE access.
-- Preserve the function, event trigger, owner and all app RPC permissions.
begin;
set local lock_timeout = '5s';
set local statement_timeout = '30s';

do $$
declare helper regprocedure := to_regprocedure('public.rls_auto_enable()');
begin
    -- Fresh/local databases may not have Supabase's platform-managed helper.
    if helper is not null then
        if (select prorettype from pg_proc where oid = helper) <> 'event_trigger'::regtype then
            raise exception 'Unexpected rls_auto_enable signature; review before changing permissions';
        end if;
        revoke execute on function public.rls_auto_enable() from public, anon, authenticated;
    end if;
end;
$$;

commit;
