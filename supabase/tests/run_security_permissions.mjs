// Isolated PostgreSQL rehearsal only. Never connects to a Supabase project.
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
const { PGlite } = await import(process.argv[2] ?? '@electric-sql/pglite');
const root = fileURLToPath(new URL('../', import.meta.url));
const target = '20261228023220_restrict_internal_rls_helper.sql';
const migration = readFileSync(root + 'migrations/' + target, 'utf8');
const helperFixture = `
    create function public.rls_auto_enable() returns event_trigger
    language plpgsql security definer set search_path = pg_catalog as $$
    declare cmd record;
    begin
        for cmd in select * from pg_event_trigger_ddl_commands()
            where command_tag in ('CREATE TABLE','CREATE TABLE AS','SELECT INTO')
                and object_type in ('table','partitioned table') loop
            if cmd.schema_name = 'public' then
                execute format('alter table %s enable row level security', cmd.objid::regclass);
            end if;
        end loop;
    end; $$;
    create event trigger ensure_rls on ddl_command_end
        when tag in ('CREATE TABLE','CREATE TABLE AS','SELECT INTO')
        execute function public.rls_auto_enable();`;

async function database(helper) {
    const db = new PGlite();
    await db.exec(`create role anon; create role authenticated; create schema auth;
        create table auth.users(id uuid primary key, email text);
        create function auth.uid() returns uuid language sql stable as $$ select
            coalesce(nullif(current_setting('request.jwt.claim.sub',true),''),
            nullif(current_setting('request.jwt.claims',true),'')::jsonb->>'sub')::uuid $$;
        create function auth.role() returns text language sql stable as $$ select
            nullif(current_setting('request.jwt.claims',true),'')::jsonb->>'role' $$;
        grant usage on schema auth to anon,authenticated;
        grant execute on function auth.uid(),auth.role() to anon,authenticated;`);
    if (helper) await db.exec(helperFixture);
    for (const name of readdirSync(root + 'migrations').sort().filter(n => n < target && n.endsWith('.sql'))) {
        await db.exec(readFileSync(root + 'migrations/' + name, 'utf8'));
    }
    return db;
}
const helperPermission = async db => (await db.query(`select
    has_function_privilege('anon','public.rls_auto_enable()','execute') as anon,
    has_function_privilege('authenticated','public.rls_auto_enable()','execute') as authenticated`)).rows[0];

for (const helper of [true, false]) {
    const db = await database(helper);
    try {
        if (helper) assert.deepEqual(await helperPermission(db), { anon: true, authenticated: true });
        // A failed deployment must roll back the permission change as well.
        const failed = migration.replace(/commit;\s*$/i,
            () => "do $$ begin raise exception 'forced permission failure'; end $$; commit;");
        assert.notEqual(failed, migration);
        await assert.rejects(() => db.exec(failed), /forced permission failure/);
        await db.exec('rollback;');
        if (helper) assert.deepEqual(await helperPermission(db), { anon: true, authenticated: true });
        await db.exec(migration);
        await db.exec(migration); // Safe replay; no helper recreation or privilege widening.
        if (helper) assert.deepEqual(await helperPermission(db), { anon: false, authenticated: false });
        for (const name of readdirSync(root + 'migrations').sort().filter(n => n > target && n.endsWith('.sql'))) {
            await db.exec(readFileSync(root + 'migrations/' + name, 'utf8'));
        }
        for (const name of readdirSync(root + 'tests').filter(n => n.endsWith('.sql')).sort()) {
            await db.exec(`select set_config('request.jwt.claim.sub','',false),
                set_config('request.jwt.claims','{}',false)`);
            await db.exec(readFileSync(root + 'tests/' + name, 'utf8'));
            console.log(`PASS ${helper ? 'platform helper' : 'no platform helper'}: ${name}`);
        }
        assert.equal((await db.query("select to_regclass('public.spool_security_rls_probe') as probe")).rows[0].probe, null);
        console.log(`PASS rollback, safe replay and probe cleanup (${helper ? 'platform helper' : 'no platform helper'})`);
    } finally { await db.close(); }
}
