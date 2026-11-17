create table if not exists wowforeverassistant.assistant_diagnostics (
  id bigint generated always as identity primary key,
  user_id uuid not null,
  request_id uuid not null,
  mode text,
  outcome text not null,
  phase text not null,
  transcript text,
  language text,
  context text,
  classification text,
  classification_data jsonb not null default '{}'::jsonb,
  response jsonb,
  error_code text,
  error_detail jsonb,
  durations jsonb not null default '{}'::jsonb,
  usage jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);

create index if not exists assistant_diagnostics_created_at_idx
  on wowforeverassistant.assistant_diagnostics (created_at);

alter table wowforeverassistant.assistant_diagnostics enable row level security;
grant select, insert on wowforeverassistant.assistant_diagnostics to service_role;
grant usage, select on sequence wowforeverassistant.assistant_diagnostics_id_seq to service_role;

create or replace function wowforeverassistant.assistant_diagnostics_purge()
returns bigint language plpgsql security definer set search_path = '' as $$
declare v_deleted bigint;
begin
  delete from wowforeverassistant.assistant_diagnostics
    where created_at < now() - interval '7 days';
  get diagnostics v_deleted = row_count;
  return v_deleted;
end $$;

revoke all on function wowforeverassistant.assistant_diagnostics_purge() from public, anon, authenticated;
grant execute on function wowforeverassistant.assistant_diagnostics_purge() to service_role;
