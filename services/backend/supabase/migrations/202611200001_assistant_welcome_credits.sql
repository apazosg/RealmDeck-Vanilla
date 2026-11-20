alter table wowforeverassistant.assistant_ledger
  drop constraint assistant_ledger_kind_check;
alter table wowforeverassistant.assistant_ledger
  add constraint assistant_ledger_kind_check check (kind in ('purchase', 'usage', 'refund', 'manual', 'welcome'));

create table wowforeverassistant.assistant_welcome_eligibility (
  user_id uuid primary key references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  granted_at timestamptz
);
alter table wowforeverassistant.assistant_welcome_eligibility enable row level security;
revoke all on wowforeverassistant.assistant_welcome_eligibility from public, anon, authenticated, service_role;

create function wowforeverassistant.assistant_mark_welcome_eligible()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
  if new.raw_user_meta_data ->> 'assistant_origin' = 'wow-forever-assistant' then
    insert into wowforeverassistant.assistant_welcome_eligibility(user_id)
      values (new.id) on conflict (user_id) do nothing;
  end if;
  return new;
end $$;

create trigger assistant_welcome_eligibility_on_signup
after insert on auth.users
for each row execute function wowforeverassistant.assistant_mark_welcome_eligible();

create function wowforeverassistant.assistant_welcome_pending(p_user uuid)
returns boolean language sql security definer set search_path = '' as $$
  select exists (
    select 1 from wowforeverassistant.assistant_welcome_eligibility e
    where e.user_id = p_user and e.granted_at is null
  )
$$;

create function wowforeverassistant.assistant_grant_welcome_credit(
  p_user uuid, p_eur_usd numeric, p_fx_date date, p_credits_per_usd bigint
)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_credits bigint;
  v_balance bigint;
  v_granted boolean := false;
begin
  perform pg_advisory_xact_lock(hashtextextended(p_user::text, 0));
  if p_eur_usd is null or p_eur_usd <= 0 or p_fx_date is null
    or p_credits_per_usd is null or p_credits_per_usd <= 0 then
    raise exception 'invalid welcome credit conversion';
  end if;
  update wowforeverassistant.assistant_welcome_eligibility
    set granted_at = now()
    where user_id = p_user and granted_at is null;
  v_granted := found;
  if v_granted then
    v_credits := floor(1 * 0.60 * p_eur_usd * p_credits_per_usd)::bigint;
    if v_credits <= 0 then raise exception 'invalid welcome credit conversion'; end if;
    insert into wowforeverassistant.assistant_ledger(user_id, kind, credits, reference, metadata)
      values (p_user, 'welcome', v_credits, 'welcome:' || p_user::text,
        jsonb_build_object('nominalEUR', 1, 'costFraction', 0.60, 'budgetEUR', 0.60,
          'EURUSD', p_eur_usd, 'fxDate', p_fx_date, 'creditsPerUSD', p_credits_per_usd));
  end if;
  select coalesce(sum(credits), 0) into v_balance
    from wowforeverassistant.assistant_ledger where user_id = p_user;
  return jsonb_build_object('balance', v_balance, 'already_applied', not v_granted);
end $$;

revoke all on function wowforeverassistant.assistant_mark_welcome_eligible() from public, anon, authenticated;
revoke all on function wowforeverassistant.assistant_welcome_pending(uuid) from public, anon, authenticated;
revoke all on function wowforeverassistant.assistant_grant_welcome_credit(uuid, numeric, date, bigint) from public, anon, authenticated;
grant execute on function wowforeverassistant.assistant_welcome_pending(uuid) to service_role;
grant execute on function wowforeverassistant.assistant_grant_welcome_credit(uuid, numeric, date, bigint) to service_role;
