create table wowforeverassistant.diagnostic_reports (
  id bigint generated always as identity primary key,
  installation_id uuid not null,
  session_id uuid not null,
  report_id uuid not null,
  occurred_at timestamptz not null,
  received_at timestamptz not null default now(),
  payload jsonb not null,
  unique (installation_id, session_id, report_id)
);
create index diagnostic_reports_retention_idx on wowforeverassistant.diagnostic_reports (received_at);
create index diagnostic_reports_session_idx on wowforeverassistant.diagnostic_reports (installation_id, session_id, id);
create index diagnostic_reports_request_idx on wowforeverassistant.diagnostic_reports ((payload #>> '{assistant,requestId}'));

create table wowforeverassistant.performance_reports (
  id bigint generated always as identity primary key,
  installation_id uuid not null,
  session_id uuid not null,
  report_id uuid not null,
  report_key text not null,
  started_at timestamptz not null,
  ended_at timestamptz not null,
  received_at timestamptz not null default now(),
  payload jsonb,
  payload_hash text not null,
  unique (installation_id, session_id, report_id)
);
create index performance_reports_retention_idx on wowforeverassistant.performance_reports (received_at) where payload is not null;
create index performance_reports_scope_idx on wowforeverassistant.performance_reports (installation_id, id);
create index performance_reports_time_idx on wowforeverassistant.performance_reports (ended_at, started_at);

create table wowforeverassistant.performance_rollups (
  id bigint generated always as identity unique,
  kind text not null check (kind in ('sessions', 'daily')),
  installation_id uuid not null,
  session_id uuid not null,
  day date not null,
  report_day date not null,
  context jsonb not null,
  context_key text not null,
  source text not null,
  started_at timestamptz not null,
  ended_at timestamptz not null,
  last_received_at timestamptz not null,
  report_ids text[] not null,
  session_keys text[] not null,
  metrics jsonb not null,
  primary key (kind, day, context_key, source, installation_id, session_id)
);
create index performance_sessions_retention_idx on wowforeverassistant.performance_rollups (last_received_at) where kind='sessions';
create index performance_daily_retention_idx on wowforeverassistant.performance_rollups (day) where kind='daily';
create index performance_rollups_scope_idx on wowforeverassistant.performance_rollups (installation_id, session_id);
create index performance_rollups_report_ids_idx on wowforeverassistant.performance_rollups using gin (report_ids);

alter table wowforeverassistant.diagnostic_reports enable row level security;
alter table wowforeverassistant.performance_reports enable row level security;
alter table wowforeverassistant.performance_rollups enable row level security;
revoke all on wowforeverassistant.diagnostic_reports, wowforeverassistant.performance_reports, wowforeverassistant.performance_rollups from public, anon, authenticated;
grant select on wowforeverassistant.diagnostic_reports, wowforeverassistant.performance_reports, wowforeverassistant.performance_rollups to service_role;

create function wowforeverassistant.diagnostic_reports_store(p_reports jsonb)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare r jsonb; n integer := 0; existing jsonb;
begin
  for r in select value from jsonb_array_elements(p_reports) loop
    insert into wowforeverassistant.diagnostic_reports(installation_id, session_id, report_id, occurred_at, payload)
      values ((r->>'installationId')::uuid, (r->>'sessionId')::uuid, (r->>'reportId')::uuid, (r->>'occurredAt')::timestamptz, r)
      on conflict (installation_id, session_id, report_id) do nothing;
    if found then n := n + 1;
    else
       select payload into existing from wowforeverassistant.diagnostic_reports where installation_id=(r->>'installationId')::uuid and session_id=(r->>'sessionId')::uuid and report_id=(r->>'reportId')::uuid;
      if existing is distinct from r then raise exception 'report-id-conflict:%', r->>'reportId'; end if;
    end if;
  end loop;
  return jsonb_build_object('stored', n);
end $$;

create function wowforeverassistant.performance_metrics_add(a jsonb, b jsonb)
returns jsonb language plpgsql immutable set search_path = '' as $$
declare h jsonb := '[]'::jsonb; i integer; samples numeric; fps_sum numeric; fps_sq numeric; interval_count numeric; total_time numeric; total numeric; running numeric; p50 numeric:=0; p95 numeric:=0; p99 numeric:=0;
begin
  for i in 0..1001 loop h := h || jsonb_build_array(coalesce((a->'histogram'->>i)::numeric,0)+coalesce((b->'histogram'->>i)::numeric,0)); end loop;
  samples := coalesce((a->>'samples')::numeric,case when a ? 'fps' then 1 else 0 end)+coalesce((b->>'samples')::numeric,case when b ? 'fps' then 1 else 0 end);
  fps_sum := coalesce((a->>'fpsSum')::numeric,(a->>'fps')::numeric,0)+coalesce((b->>'fpsSum')::numeric,(b->>'fps')::numeric,0);
  fps_sq := coalesce((a->>'fpsSquaredSum')::numeric,case when a ? 'fps' then power((a->>'fps')::numeric,2) else 0 end)+coalesce((b->>'fpsSquaredSum')::numeric,case when b ? 'fps' then power((b->>'fps')::numeric,2) else 0 end);
  interval_count := coalesce((a->>'intervalCount')::numeric,0)+coalesce((b->>'intervalCount')::numeric,0);
  total_time := coalesce((a->>'totalFrameTimeNs')::numeric,0)+coalesce((b->>'totalFrameTimeNs')::numeric,0);
  total := 0; for i in 0..1001 loop total := total + (h->>i)::numeric; end loop;
  running := 0;
  if total > 0 then
    for i in 0..1001 loop
      running := running + (h->>i)::numeric;
      if p50=0 and running >= ceil(total*.5) then p50:=least(i+1,1001); end if;
      if p95=0 and running >= ceil(total*.95) then p95:=least(i+1,1001); end if;
      if p99=0 and running >= ceil(total*.99) then p99:=least(i+1,1001); end if;
    end loop;
  end if;
  return jsonb_build_object('source',coalesce(a->>'source',b->>'source','unknown'),
    'durationMs',coalesce((a->>'durationMs')::numeric,0)+coalesce((b->>'durationMs')::numeric,0),
    'frameCount',coalesce((a->>'frameCount')::numeric,0)+coalesce((b->>'frameCount')::numeric,0),
    'intervalCount',interval_count,'totalFrameTimeNs',total_time,'histogram',h,
    'stuttersOver50ms',coalesce((a->>'stuttersOver50ms')::numeric,0)+coalesce((b->>'stuttersOver50ms')::numeric,0),
    'stuttersOver100ms',coalesce((a->>'stuttersOver100ms')::numeric,0)+coalesce((b->>'stuttersOver100ms')::numeric,0),
    'fps',case when total_time=0 then 0 else interval_count*1000000000/total_time end,
    'p50Ms',p50,'p95Ms',p95,'p99Ms',p99,'samples',samples,'fpsSum',fps_sum,'fpsSquaredSum',fps_sq,
    'intervalFpsStdDev',case when samples=0 then 0 else sqrt(greatest(0,fps_sq/samples-power(fps_sum/samples,2))) end,
    'hours',(coalesce((a->>'durationMs')::numeric,0)+coalesce((b->>'durationMs')::numeric,0))/3600000,
    'percentileOverflowLowerBoundMs',1001);
end $$;

create function wowforeverassistant.performance_reports_store(p_reports jsonb)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare r jsonb; storage jsonb; stored_payload jsonb; inserted boolean; old_hash text; v_report_id uuid; install_id uuid; sess_id uuid; day_value date; ctx jsonb; ctx_key text; report_key text; session_key text; payload_hash text; src text; metric jsonb; k text; sid text;
begin
  perform pg_advisory_xact_lock(hashtextextended('performance-reports-store', 0));
  for r in select value from jsonb_array_elements(p_reports) loop
    inserted := false;
    stored_payload := r->'report'; storage := r->'storage';
    v_report_id := (stored_payload->>'reportId')::uuid; install_id := (stored_payload->>'installationId')::uuid; sess_id := (stored_payload->>'sessionId')::uuid;
    payload_hash := storage->>'payloadHash';
    report_key := storage->>'reportKey'; session_key := storage->>'sessionKey'; ctx_key := storage->>'contextKey';
    insert into wowforeverassistant.performance_reports(installation_id,session_id,report_id,report_key,started_at,ended_at,payload,payload_hash)
       values (install_id,sess_id,v_report_id,report_key,(stored_payload->>'startedAt')::timestamptz,(stored_payload->>'endedAt')::timestamptz,stored_payload,payload_hash)
      on conflict (installation_id,session_id,report_id) do nothing returning true into inserted;
    if not coalesce(inserted,false) then
      select pr.payload_hash into old_hash from wowforeverassistant.performance_reports pr where pr.installation_id=install_id and pr.session_id=sess_id and pr.report_id=v_report_id;
      if old_hash is distinct from payload_hash then raise exception 'report-id-conflict:%', v_report_id; end if;
      continue;
    end if;
    day_value := (((stored_payload->>'endedAt')::timestamptz at time zone 'UTC')::date); ctx := stored_payload->'context'; src := stored_payload#>>'{metrics,source}'; metric := stored_payload->'metrics';
    sid := session_key;
    foreach k in array array['sessions','daily'] loop
      insert into wowforeverassistant.performance_rollups(kind,installation_id,session_id,day,report_day,context,context_key,source,started_at,ended_at,last_received_at,report_ids,session_keys,metrics)
      values(k,case when k='sessions' then install_id else '00000000-0000-0000-0000-000000000000'::uuid end,case when k='sessions' then sess_id else '00000000-0000-0000-0000-000000000000'::uuid end,case when k='sessions' then date '0001-01-01' else day_value end,day_value,ctx,ctx_key,src,
         (stored_payload->>'startedAt')::timestamptz,(stored_payload->>'endedAt')::timestamptz,now(),array[report_key],array[sid],wowforeverassistant.performance_metrics_add('{}'::jsonb,metric))
      on conflict (kind,day,context_key,source,installation_id,session_id) do update set
        started_at=least(performance_rollups.started_at,excluded.started_at), ended_at=greatest(performance_rollups.ended_at,excluded.ended_at),
        last_received_at=greatest(performance_rollups.last_received_at,excluded.last_received_at),
        report_ids=(select array_agg(distinct x order by x) from unnest(performance_rollups.report_ids || excluded.report_ids) x),
        session_keys=(select array_agg(distinct x order by x) from unnest(performance_rollups.session_keys || excluded.session_keys) x),
        metrics=wowforeverassistant.performance_metrics_add(performance_rollups.metrics,excluded.metrics);
    end loop;
  end loop;
  return jsonb_build_object('stored',true);
end $$;

create function wowforeverassistant.diagnostic_reports_purge()
returns bigint language plpgsql security definer set search_path = '' as $$
declare affected bigint;
begin
  delete from wowforeverassistant.diagnostic_reports where received_at < now()-interval '30 days'; get diagnostics affected=row_count;
  return affected;
end $$;

create function wowforeverassistant.performance_reports_purge()
returns bigint language plpgsql security definer set search_path = '' as $$
declare n bigint := 0; affected bigint;
begin
  perform pg_advisory_xact_lock(hashtextextended('performance-reports-store', 0));
  update wowforeverassistant.performance_reports set payload=null where received_at < now()-interval '30 days' and payload is not null; get diagnostics affected=row_count; n:=n+affected;
  delete from wowforeverassistant.performance_rollups where (kind='sessions' and last_received_at < now()-interval '90 days') or (kind='daily' and day < ((now() at time zone 'UTC')::date-interval '1 year')::date); get diagnostics affected=row_count; n:=n+affected;
  delete from wowforeverassistant.performance_reports pr where pr.payload is null and not exists (select 1 from wowforeverassistant.performance_rollups r where r.report_ids @> array[pr.report_key]);
  return n;
end $$;

revoke all on function wowforeverassistant.diagnostic_reports_store(jsonb), wowforeverassistant.performance_reports_store(jsonb), wowforeverassistant.performance_metrics_add(jsonb,jsonb), wowforeverassistant.diagnostic_reports_purge(), wowforeverassistant.performance_reports_purge() from public, anon, authenticated;
grant execute on function wowforeverassistant.diagnostic_reports_store(jsonb), wowforeverassistant.performance_reports_store(jsonb), wowforeverassistant.diagnostic_reports_purge(), wowforeverassistant.performance_reports_purge() to service_role;
