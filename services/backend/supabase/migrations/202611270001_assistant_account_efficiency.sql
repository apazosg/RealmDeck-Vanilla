create index if not exists assistant_ledger_user_id_id_idx
  on wowforeverassistant.assistant_ledger (user_id, id desc);

create or replace function wowforeverassistant.assistant_account(p_user uuid)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare v_balance bigint;
begin
  perform pg_advisory_xact_lock(hashtextextended(p_user::text, 0));
  if not exists (select 1 from auth.users where id = p_user) then raise exception 'unauthenticated'; end if;
  select coalesce(sum(credits), 0) into v_balance from wowforeverassistant.assistant_ledger where user_id = p_user;
  return jsonb_build_object(
    'balance', v_balance,
    'welcomePending', exists (select 1 from wowforeverassistant.assistant_welcome_eligibility where user_id = p_user and granted_at is null),
    'ledger', coalesce((
      select jsonb_agg(jsonb_build_object(
        'id', id, 'kind', kind, 'credits', credits, 'createdAt', created_at,
        'nominalEUR', case when kind in ('manual', 'welcome') then metadata->>'nominalEUR' end
      ) order by created_at desc) from wowforeverassistant.assistant_ledger where user_id = p_user
    ), '[]'::jsonb)
  );
end $$;

create or replace function wowforeverassistant.assistant_account_summary(p_user uuid)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare result jsonb;
begin
  perform pg_advisory_xact_lock(hashtextextended(p_user::text, 0));
  if not exists (select 1 from auth.users where id = p_user) then raise exception 'unauthenticated'; end if;
  with rows as (
    select id, kind, credits,
      case when kind in ('manual','welcome') and metadata->>'nominalEUR' ~ '^[0-9]+([.][0-9]+)?$'
        then (metadata->>'nominalEUR')::numeric end nominal
    from wowforeverassistant.assistant_ledger where user_id = p_user
  ), validity as (
    select coalesce(bool_and(
      (kind in ('manual','welcome') and credits > 0 and nominal is not null and nominal > 0)
      or (kind = 'usage' and credits < 0)
    ), true) and coalesce(bool_and(balance >= 0), true) ok
    from (select rows.*, sum(credits) over (order by id) balance from rows) balances
  ), lots as (
    select id, credits::numeric q, nominal,
      coalesce(sum(credits::numeric) over (order by id rows between unbounded preceding and 1 preceding), 0) a
    from rows where kind in ('manual','welcome') and credits > 0 and nominal > 0
  ), totals as (
    select coalesce(sum(credits),0) balance, coalesce(-sum(credits) filter (where kind='usage'),0) consumed
    from rows
  ), value as (
    select coalesce(sum(round(nominal * greatest(0, least(q, a + q - totals.consumed)) / q, 2)),0) balance_eur
    from lots cross join totals
  )
  select jsonb_build_object(
    'balance', totals.balance,
    'consumedCredits', totals.consumed,
    'welcomePending', exists (select 1 from wowforeverassistant.assistant_welcome_eligibility where user_id=p_user and granted_at is null),
    'eur', case when validity.ok then jsonb_build_object(
      'balance', to_char(value.balance_eur, 'FM999999999999999999999999999999990.00'),
      'consumed', to_char(coalesce((select sum(round(nominal,2)) from lots),0)-value.balance_eur, 'FM999999999999999999999999999999990.00')
    ) else null end
  ) into result from totals cross join value cross join validity;
  return result;
end $$;

create or replace function wowforeverassistant.assistant_account_ledger(p_user uuid, p_cursor bigint default null)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare result jsonb;
begin
  perform pg_advisory_xact_lock(hashtextextended(p_user::text, 0));
  if not exists (select 1 from auth.users where id = p_user) then raise exception 'unauthenticated'; end if;
  if p_cursor is not null and p_cursor <= 0 then raise exception 'invalid cursor'; end if;
  with page as (
    select id, kind, credits, created_at,
      case when kind in ('manual','welcome') and metadata->>'nominalEUR' ~ '^[0-9]+([.][0-9]+)?$'
        then (metadata->>'nominalEUR')::numeric end nominal
    from wowforeverassistant.assistant_ledger
    where user_id=p_user and id <= coalesce(p_cursor - 1, 9223372036854775807::bigint)
    order by id desc limit 21
  ), rows as (
    select id, kind, credits,
      case when kind in ('manual','welcome') and metadata->>'nominalEUR' ~ '^[0-9]+([.][0-9]+)?$'
        then (metadata->>'nominalEUR')::numeric end nominal
    from wowforeverassistant.assistant_ledger where user_id=p_user
  ), validity as (
    select coalesce(bool_and(
      (kind in ('manual','welcome') and credits > 0 and nominal is not null and nominal > 0)
      or (kind='usage' and credits < 0)
    ),true) and coalesce(bool_and(balance >= 0),true) ok,
      coalesce(-sum(credits) filter (where kind='usage' and id < (select min(id) from page)),0) prior_use
    from (select rows.*, sum(credits) over (order by id) balance from rows) balances
  ), lots as (
    select id, credits::numeric q, nominal,
      coalesce(sum(credits::numeric) over (order by id rows between unbounded preceding and 1 preceding),0) a
    from rows where kind in ('manual','welcome') and credits > 0 and nominal > 0
  ), usages as (
    -- The prefix covers earlier ledger rows; the window only visits this page.
    select id, (select prior_use from validity)
      + sum(-credits::numeric) over (order by id rows unbounded preceding) after_use
    from page where kind='usage'
  ), item as (
    select page.*,
      case when page.kind in ('manual','welcome') then page.nominal
        when page.kind='usage' and validity.ok then (
            select coalesce(sum(round(l.nominal * greatest(0,least(l.q,l.a+l.q-u.after_use))/l.q,2)
              - round(l.nominal * greatest(0,least(l.q,l.a+l.q-u.after_use-page.credits))/l.q,2)),0)
           from lots l where l.a < u.after_use and l.a+l.q > u.after_use+page.credits
         ) end amount
    from page cross join validity left join usages u using(id)
  ), limited as (
    select * from item order by id desc limit 20
  )
  select jsonb_build_object(
    'ledger', coalesce((select jsonb_agg(jsonb_build_object(
      'id', id::text, 'kind', kind, 'credits', credits, 'createdAt', created_at,
      'nominalEUR', case when kind in ('manual','welcome') and nominal is not null then nominal::text end,
      'amountEUR', case when amount is not null then to_char(amount, 'FM999999999999999999999999999999990.00') end
    ) order by id desc) from limited),'[]'::jsonb),
    'nextCursor', case when (select count(*) from page) > 20
      then (select min(id)::text from limited) else null end
  ) into result;
  return result;
end $$;

revoke all on function wowforeverassistant.assistant_account(uuid), wowforeverassistant.assistant_account_summary(uuid), wowforeverassistant.assistant_account_ledger(uuid,bigint) from public, anon, authenticated;
grant execute on function wowforeverassistant.assistant_account(uuid), wowforeverassistant.assistant_account_summary(uuid), wowforeverassistant.assistant_account_ledger(uuid,bigint) to service_role;

create index if not exists assistant_requests_audio_expiry_idx
  on wowforeverassistant.assistant_requests (updated_at)
  where status='completed' and response#>'{result,audio}' is not null;

create or replace function wowforeverassistant.diagnostic_reports_purge()
returns bigint language plpgsql security definer set search_path = '' as $$
declare affected bigint;
begin
  delete from wowforeverassistant.diagnostic_reports where received_at < now()-interval '30 days';
  get diagnostics affected=row_count;
  update wowforeverassistant.assistant_requests
    set response=response#-'{result,audio}'
    where status='completed' and updated_at < now()-interval '24 hours'
      and response#>'{result,audio}' is not null;
  return affected;
end $$;
