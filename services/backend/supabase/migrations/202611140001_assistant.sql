create schema if not exists wowforeverassistant;
grant usage on schema wowforeverassistant to service_role;

create table if not exists wowforeverassistant.assistant_ledger (
  id bigint generated always as identity primary key,
  user_id uuid not null references auth.users(id) on delete cascade,
  kind text not null check (kind in ('purchase', 'usage', 'refund')),
  credits bigint not null check (credits <> 0),
  reference text not null,
  created_at timestamptz not null default now(),
  unique (kind, reference)
);

create table if not exists wowforeverassistant.assistant_requests (
  user_id uuid not null references auth.users(id) on delete cascade,
  request_id uuid not null,
  fingerprint text not null,
  status text not null check (status in ('started', 'completed', 'failed')),
  reserved bigint not null check (reserved >= 0),
  actual bigint,
  response jsonb,
  attempt_id uuid not null default gen_random_uuid(),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  primary key (user_id, request_id)
);

alter table wowforeverassistant.assistant_requests add column if not exists attempt_id uuid;
update wowforeverassistant.assistant_requests set attempt_id = gen_random_uuid() where attempt_id is null;
alter table wowforeverassistant.assistant_requests alter column attempt_id set default gen_random_uuid();
alter table wowforeverassistant.assistant_requests alter column attempt_id set not null;

create table if not exists wowforeverassistant.assistant_payments (
  session_id text primary key,
  payment_intent text unique,
  user_id uuid not null references auth.users(id) on delete cascade,
  credits bigint not null check (credits > 0),
  amount_total bigint not null check (amount_total >= 0),
  created_at timestamptz not null default now()
);

create table if not exists wowforeverassistant.assistant_refunds (
  refund_id text primary key,
  session_id text not null references wowforeverassistant.assistant_payments(session_id),
  amount bigint not null check (amount > 0),
  credits bigint not null check (credits >= 0),
  created_at timestamptz not null default now()
);

create table if not exists wowforeverassistant.assistant_pending_refunds (
  refund_id text primary key,
  payment_intent text not null,
  amount bigint not null check (amount > 0),
  created_at timestamptz not null default now()
);

alter table wowforeverassistant.assistant_ledger enable row level security;
alter table wowforeverassistant.assistant_requests enable row level security;
alter table wowforeverassistant.assistant_payments enable row level security;
alter table wowforeverassistant.assistant_refunds enable row level security;
alter table wowforeverassistant.assistant_pending_refunds enable row level security;

create or replace function wowforeverassistant.assistant_account(p_user uuid)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare v_balance bigint;
begin
  perform pg_advisory_xact_lock(hashtextextended(p_user::text, 0));
  if not exists (select 1 from auth.users where id = p_user) then raise exception 'unauthenticated'; end if;
  select coalesce(sum(credits), 0) into v_balance from wowforeverassistant.assistant_ledger where user_id = p_user;
  return jsonb_build_object(
    'balance', v_balance,
    'ledger', coalesce((select jsonb_agg(jsonb_build_object('id', id, 'kind', kind, 'credits', credits, 'createdAt', created_at) order by created_at desc) from wowforeverassistant.assistant_ledger where user_id = p_user), '[]'::jsonb)
  );
end $$;

create or replace function wowforeverassistant.assistant_request_start(p_user uuid, p_request_id uuid, p_fingerprint text, p_reserve bigint)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare v_row wowforeverassistant.assistant_requests%rowtype; v_balance bigint; v_reserved bigint; v_existing boolean;
begin
  perform pg_advisory_xact_lock(hashtextextended(p_user::text, 0));
  if p_reserve < 0 or p_reserve > 1000000000000 then raise exception 'invalid reservation'; end if;
  select * into v_row from wowforeverassistant.assistant_requests where user_id = p_user and request_id = p_request_id for update;
  v_existing := found;
  if v_existing then
    if v_row.fingerprint <> p_fingerprint then raise exception 'request-id-conflict'; end if;
    if v_row.status = 'completed' then return jsonb_build_object('status', 'completed', 'response', v_row.response); end if;
    if v_row.status = 'started' and v_row.updated_at > now() - interval '15 minutes' then
      return jsonb_build_object('status', 'in-progress');
    end if;
    if v_row.status not in ('failed', 'started') then raise exception 'request-id-conflict'; end if;
  end if;
  select coalesce(sum(credits), 0) into v_balance from wowforeverassistant.assistant_ledger where user_id = p_user;
  select coalesce(sum(reserved), 0) into v_reserved from wowforeverassistant.assistant_requests where user_id = p_user and status = 'started' and updated_at > now() - interval '15 minutes';
  if v_balance - v_reserved < p_reserve then raise exception 'insufficient-credits' using errcode = 'P0001'; end if;
  if v_existing then
    update wowforeverassistant.assistant_requests
      set status = 'started', reserved = p_reserve, actual = null, response = null,
          attempt_id = gen_random_uuid(), updated_at = now()
      where user_id = p_user and request_id = p_request_id
      returning * into v_row;
  else
    insert into wowforeverassistant.assistant_requests(user_id, request_id, fingerprint, status, reserved)
      values (p_user, p_request_id, p_fingerprint, 'started', p_reserve)
      returning * into v_row;
  end if;
  return jsonb_build_object('status', 'started', 'attempt_id', v_row.attempt_id);
end $$;

drop function if exists wowforeverassistant.assistant_request_complete(uuid, uuid, bigint, jsonb);
create or replace function wowforeverassistant.assistant_request_complete(p_user uuid, p_request_id uuid, p_attempt_id uuid, p_actual bigint, p_response jsonb)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare v_row wowforeverassistant.assistant_requests%rowtype; v_balance bigint; v_reserved bigint; v_response jsonb;
begin
  perform pg_advisory_xact_lock(hashtextextended(p_user::text, 0));
  select * into v_row from wowforeverassistant.assistant_requests where user_id = p_user and request_id = p_request_id for update;
  if not found then raise exception 'request-not-found'; end if;
  if v_row.status = 'completed' then return v_row.response; end if;
  if v_row.status <> 'started' or v_row.attempt_id <> p_attempt_id or p_actual < 0 then raise exception 'request-not-active'; end if;
  if p_actual > v_row.reserved then raise exception 'reservation-exceeded'; end if;
  select coalesce(sum(credits), 0) into v_balance from wowforeverassistant.assistant_ledger where user_id = p_user;
  select coalesce(sum(reserved), 0) into v_reserved from wowforeverassistant.assistant_requests where user_id = p_user and status = 'started' and updated_at > now() - interval '15 minutes' and request_id <> p_request_id;
  if v_balance - v_reserved < p_actual then raise exception 'insufficient-credits'; end if;
  if p_actual > 0 then insert into wowforeverassistant.assistant_ledger(user_id, kind, credits, reference) values (p_user, 'usage', -p_actual, p_user::text || ':' || p_request_id::text); end if;
  v_response := p_response || jsonb_build_object('balance', v_balance - p_actual);
  update wowforeverassistant.assistant_requests set status = 'completed', actual = p_actual, response = v_response, updated_at = now() where user_id = p_user and request_id = p_request_id;
  return v_response;
end $$;

drop function if exists wowforeverassistant.assistant_request_fail(uuid, uuid);
create or replace function wowforeverassistant.assistant_request_fail(p_user uuid, p_request_id uuid, p_attempt_id uuid)
returns void language sql security definer set search_path = '' as $$
  update wowforeverassistant.assistant_requests set status = 'failed', reserved = 0, updated_at = now() where user_id = p_user and request_id = p_request_id and attempt_id = p_attempt_id and status = 'started';
$$;

create or replace function wowforeverassistant.assistant_payment_credit(p_user uuid, p_session text, p_payment_intent text, p_credits bigint, p_amount bigint)
returns void language plpgsql security definer set search_path = '' as $$
declare v_created boolean; v_refund record;
begin
  if p_payment_intent is not null then perform pg_advisory_xact_lock(1, hashtext(p_payment_intent)); end if;
  perform pg_advisory_xact_lock(hashtextextended(p_user::text, 0));
  if p_credits <= 0 or p_amount < 0 then raise exception 'invalid payment'; end if;
   insert into wowforeverassistant.assistant_payments(session_id, payment_intent, user_id, credits, amount_total) values (p_session, p_payment_intent, p_user, p_credits, p_amount) on conflict (session_id) do nothing;
  v_created := found;
   if v_created then insert into wowforeverassistant.assistant_ledger(user_id, kind, credits, reference) values (p_user, 'purchase', p_credits, p_session); end if;
  if v_created and p_payment_intent is not null then
     for v_refund in select refund_id, amount from wowforeverassistant.assistant_pending_refunds where payment_intent = p_payment_intent loop
       perform wowforeverassistant.assistant_payment_refund(p_payment_intent, v_refund.refund_id, v_refund.amount);
       delete from wowforeverassistant.assistant_pending_refunds where refund_id = v_refund.refund_id;
    end loop;
  end if;
end $$;

create or replace function wowforeverassistant.assistant_payment_refund(p_intent text, p_refund text, p_amount bigint)
returns void language plpgsql security definer set search_path = '' as $$
declare v_payment wowforeverassistant.assistant_payments%rowtype; v_credit bigint; v_refunded bigint; v_credited bigint;
begin
  if p_intent is null then return; end if;
  perform pg_advisory_xact_lock(1, hashtext(p_intent));
  select * into v_payment from wowforeverassistant.assistant_payments where payment_intent = p_intent for update;
  if not found then
    if p_amount > 0 then insert into wowforeverassistant.assistant_pending_refunds(refund_id, payment_intent, amount) values (p_refund, p_intent, p_amount) on conflict (refund_id) do nothing; end if;
    return;
  end if;
  if v_payment.amount_total <= 0 or p_amount <= 0 then return; end if;
  perform pg_advisory_xact_lock(hashtextextended(v_payment.user_id::text, 0));
  v_refunded := coalesce((select sum(amount) from wowforeverassistant.assistant_refunds where session_id = v_payment.session_id), 0) + p_amount;
  v_credited := coalesce((select sum(credits) from wowforeverassistant.assistant_refunds where session_id = v_payment.session_id), 0);
  v_credit := greatest(0, least(v_payment.credits, ceil(v_payment.credits::numeric * least(v_refunded, v_payment.amount_total) / v_payment.amount_total)::bigint) - v_credited);
  insert into wowforeverassistant.assistant_refunds(refund_id, session_id, amount, credits) values (p_refund, v_payment.session_id, p_amount, v_credit) on conflict (refund_id) do nothing;
  if found and v_credit > 0 then insert into wowforeverassistant.assistant_ledger(user_id, kind, credits, reference) values (v_payment.user_id, 'refund', -v_credit, p_refund); end if;
end $$;

revoke all on function wowforeverassistant.assistant_account(uuid) from public, anon, authenticated;
revoke all on function wowforeverassistant.assistant_request_start(uuid, uuid, text, bigint) from public, anon, authenticated;
revoke all on function wowforeverassistant.assistant_request_complete(uuid, uuid, uuid, bigint, jsonb) from public, anon, authenticated;
revoke all on function wowforeverassistant.assistant_request_fail(uuid, uuid, uuid) from public, anon, authenticated;
revoke all on function wowforeverassistant.assistant_payment_credit(uuid, text, text, bigint, bigint) from public, anon, authenticated;
revoke all on function wowforeverassistant.assistant_payment_refund(text, text, bigint) from public, anon, authenticated;
grant execute on function wowforeverassistant.assistant_account(uuid) to service_role;
grant execute on function wowforeverassistant.assistant_request_start(uuid, uuid, text, bigint) to service_role;
grant execute on function wowforeverassistant.assistant_request_complete(uuid, uuid, uuid, bigint, jsonb) to service_role;
grant execute on function wowforeverassistant.assistant_request_fail(uuid, uuid, uuid) to service_role;
grant execute on function wowforeverassistant.assistant_payment_credit(uuid, text, text, bigint, bigint) to service_role;
grant execute on function wowforeverassistant.assistant_payment_refund(text, text, bigint) to service_role;
