// Uses only an in-memory PGlite database. It never connects to a Supabase project.
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
const { PGlite } = await import(process.argv[2] ?? '@electric-sql/pglite');
const root = fileURLToPath(new URL('../', import.meta.url));
const target = '20261226175128_stock_checkpoints.sql';
const migration = readFileSync(root + 'migrations/' + target, 'utf8');
const a = '99000000-0000-4000-8000-000000000001';
const b = '99000000-0000-4000-8000-000000000002';
const spoolId = '99100000-0000-4000-8000-000000000001';
const deletedId = '99100000-0000-4000-8000-000000000002';
const logId = '99200000-0000-4000-8000-000000000001';
const removedLogId = '99200000-0000-4000-8000-000000000002';
const batch = n => `99300000-0000-4000-8000-${String(n).padStart(12, '0')}`;
const spool = (uuid = spoolId, weight = 850) => ({ version: 1, uuid, brand: 'Legacy fixture', material: 'PLA',
    color_name: 'Black', color_hex: 123, total_weight: 1000, current_weight: weight, temp_nozzle: 200,
    temp_bed: 60, note: 'Keep original data', price: 20, timestamp: 123, dry_baseline_weight: null,
    dry_baseline_tare_grams: null, last_weighed_tare_grams: 140, last_dried_at: null });
const log = (uuid = logId, parent = spoolId, operation = 'upsert') => ({ uuid, operation,
    payload: { version: 1, uuid, spool_uuid: parent, title: 'Legacy print', grams_used: 100,
        timestamp: 123, is_failure: 0, price_per_print: 2 } });
const request = (owner, n, revision, value = spool(), logs = [], deleted = false) =>
    [owner, batch(n), value.uuid, revision, JSON.stringify(value), deleted, JSON.stringify(logs)];
const query = async (db, sql, params = []) => (await db.query(sql, params)).rows;
async function owner(db, id) {
    await db.exec('reset role; set role authenticated;');
    await query(db, `select set_config('request.jwt.claim.sub',$1,false),
        set_config('request.jwt.claims',$2,false)`, [id, JSON.stringify({ sub: id, role: 'authenticated' })]);
}
async function send(db, args) {
    return (await query(db, `select public.upload_inventory_batch($1::uuid,$2::uuid,$3::uuid,$4::bigint,
        $5::jsonb,$6::boolean,$7::jsonb) as result`, args))[0].result;
}
async function legacyDatabase() {
    const db = new PGlite();
    await db.exec(`create role anon; create role authenticated; create schema auth;
        create table auth.users(id uuid primary key, email text);
        create function auth.uid() returns uuid language sql stable as $$ select
            coalesce(nullif(current_setting('request.jwt.claim.sub',true),''),
            nullif(current_setting('request.jwt.claims',true),'')::jsonb->>'sub')::uuid $$;
        create function auth.role() returns text language sql stable as $$ select
            nullif(current_setting('request.jwt.claims',true),'')::jsonb->>'role' $$;
        grant usage on schema auth to anon,authenticated;
        grant execute on function auth.uid(),auth.role() to anon,authenticated;
        insert into auth.users(id) values ('${a}'),('${b}');`);
    for (const name of readdirSync(root + 'migrations').sort().filter(name => name < target && name.endsWith('.sql'))) {
        await db.exec(readFileSync(root + 'migrations/' + name, 'utf8'));
    }
    await owner(db, a);
    const frozen = request(a, 1, 0, spool(), [log(), log(removedLogId)]);
    const receipt = await send(db, frozen);
    assert.equal(receipt.status, 'applied');
    assert.equal((await send(db, request(a, 2, receipt.revision, spool(), [log(removedLogId, spoolId, 'delete')]))).status, 'applied');
    const created = await send(db, request(a, 3, 0, spool(deletedId), [log(logId.replace(/1$/, '3'), deletedId)]));
    assert.equal(created.status, 'applied');
    assert.equal((await send(db, request(a, 4, created.revision, spool(deletedId), [], true))).status, 'applied');
    await owner(db, b);
    const other = await send(db, request(b, 5, 0, spool(spoolId, 500), [log()]));
    assert.equal(other.status, 'applied');
    const pending = request(b, 6, other.revision, spool(spoolId, 450), [log()]);
    await db.exec('reset role;');
    return { db, frozen, receipt, pending };
}
async function snapshot(db) {
    const tables = ['auth.users', 'public.inventory_spools', 'public.inventory_usage_logs',
        'public.inventory_tombstones', 'spool_private.inventory_upload_receipts',
        'spool_private.inventory_change_counters', 'spool_private.inventory_changes'];
    const result = {};
    for (const table of tables) {
        result[table] = (await query(db, `select coalesce(jsonb_agg(to_jsonb(t)-'stock_covered'
            order by (to_jsonb(t)-'stock_covered')::text),'[]'::jsonb) as rows from ${table} t`))[0].rows;
    }
    return result;
}
async function rpcMetadata(db) {
    return query(db, `select p.proacl::text,p.prosecdef,p.proconfig::text,p.proargtypes::text,
        p.prorettype::text from pg_proc p join pg_namespace n on n.oid=p.pronamespace
        where n.nspname='public' and p.proname='upload_inventory_batch'`);
}
async function upgrade() {
    const { db, frozen, receipt, pending } = await legacyDatabase();
    try {
        const before = await snapshot(db);
        const permissions = await rpcMetadata(db);
        const versions = await query(db, `select count(*) as deleted from public.inventory_usage_logs where deleted_at is not null`);
        assert.equal(versions[0].deleted, 2);
        await db.exec(migration);
        assert.deepEqual(await snapshot(db), before);
        assert.deepEqual(await rpcMetadata(db), permissions);
        assert.equal((await query(db, 'select count(*) as known from public.inventory_usage_logs where stock_covered is not null'))[0].known, 0);
        console.log('PASS populated upgrade: live/deleted spools, history, weights, costs, UUIDs, revisions, cursors, tombstones and receipts unchanged');
        await owner(db, a);
        assert.deepEqual(await send(db, frozen), receipt);
        await db.exec('reset role;');
        assert.deepEqual(await snapshot(db), before);
        console.log('PASS exact pre-upgrade frozen request retry returns original receipt without writes');
        await owner(db, b);
        const applied = await send(db, pending);
        assert.equal(applied.status, 'applied');
        assert.equal(applied.revision, 2);
        console.log('PASS pre-upgrade queued request applies without a migration-induced conflict');
        const pull = (await query(db, 'select public.pull_inventory($1::uuid,0) as page', [b]))[0].page;
        assert.equal(pull.snapshot.spool.current_weight, 450);
        assert.equal(pull.snapshot.logs[0].stock_covered, null);
        assert.equal((await query(db, `select has_column_privilege('authenticated','public.inventory_usage_logs',
            'stock_covered','UPDATE') as allowed`))[0].allowed, false);
        console.log('PASS previous-client pull and RPC-only access to checkpoint field');
        await db.exec('reset role;');
        await query(db, "select set_config('request.jwt.claim.sub','',false),set_config('request.jwt.claims','{}',false)");
        for (const later of readdirSync(root+'migrations').filter(n=>n.endsWith('.sql') && n>target).sort()) {
            await db.exec(readFileSync(root+'migrations/'+later,'utf8'));
            console.log('PASS later migration '+later);
        }
        for (const name of readdirSync(root + 'tests').filter(name => name.endsWith('.sql')).sort()) {
            await db.exec(readFileSync(root + 'tests/' + name, 'utf8'));
            console.log('PASS SQL regression suite: ' + name);
        }
    } finally { await db.close(); }
}
async function rollback() {
    const { db } = await legacyDatabase();
    try {
        const before = await snapshot(db);
        const definition = await query(db, `select pg_get_functiondef('public.upload_inventory_batch(uuid,uuid,uuid,bigint,jsonb,boolean,jsonb)'::regprocedure) as body`);
        const permissions = await rpcMetadata(db);
        const forcedFailure = migration.replace(/commit;\s*$/i, () =>
            `do $$ begin raise exception 'forced checkpoint deployment failure'; end $$; commit;`);
        assert.notEqual(forcedFailure, migration);
        await assert.rejects(() => db.exec(forcedFailure), /forced checkpoint deployment failure/);
        await db.exec('rollback;');
        assert.deepEqual(await snapshot(db), before);
        assert.deepEqual(await rpcMetadata(db), permissions);
        assert.deepEqual(await query(db, `select pg_get_functiondef('public.upload_inventory_batch(uuid,uuid,uuid,bigint,jsonb,boolean,jsonb)'::regprocedure) as body`), definition);
        assert.equal((await query(db, `select count(*) as found from information_schema.columns where
            table_schema='public' and table_name='inventory_usage_logs' and column_name='stock_covered'`))[0].found, 0);
        console.log('PASS forced migration failure rolls back schema, RPC definition, permissions and all existing data');
    } finally { await db.close(); }
}
try { await upgrade(); await rollback(); }
catch (error) { console.error('FAIL checkpoint upgrade: ' + error.message); process.exitCode = 1; }
