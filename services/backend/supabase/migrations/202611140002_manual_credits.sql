alter table wowforeverassistant.assistant_ledger
  drop constraint assistant_ledger_kind_check;
alter table wowforeverassistant.assistant_ledger
  add constraint assistant_ledger_kind_check check (kind in ('purchase', 'usage', 'refund', 'manual'));
alter table wowforeverassistant.assistant_ledger
  add column metadata jsonb;

create or replace function wowforeverassistant.assistant_grant_manual_credits(
  p_email text,
  p_amount_eur numeric,
  p_eur_usd numeric,
  p_fx_date date,
  p_credits_per_usd bigint,
  p_reference text
)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_user_id uuid;
  v_credits bigint;
  v_balance bigint;
  v_existing wowforeverassistant.assistant_ledger%rowtype;
begin
  if p_email is null or btrim(p_email) = '' or p_amount_eur is null or p_amount_eur <= 0
    or p_eur_usd is null or p_eur_usd <= 0 or p_fx_date is null
    or p_credits_per_usd is null or p_credits_per_usd <= 0
    or p_reference is null or btrim(p_reference) = '' then
    raise exception 'invalid manual credit';
  end if;

  select id into v_user_id from auth.users where lower(email) = lower(btrim(p_email));
  if v_user_id is null then raise exception 'user-not-found'; end if;
  perform pg_advisory_xact_lock(hashtextextended(v_user_id::text, 0));
  perform pg_advisory_xact_lock(hashtextextended('manual:' || p_reference, 0));

  v_credits := floor(p_amount_eur * 0.60 * p_eur_usd * p_credits_per_usd)::bigint;
  if v_credits <= 0 then raise exception 'invalid manual credit'; end if;

  select * into v_existing from wowforeverassistant.assistant_ledger
    where kind = 'manual' and reference = p_reference for update;
  if found then
    if v_existing.user_id <> v_user_id or v_existing.credits <> v_credits
      or (v_existing.metadata->>'nominalEUR')::numeric <> p_amount_eur then
      raise exception 'manual-credit-reference-conflict';
    end if;
    select coalesce(sum(credits), 0) into v_balance
      from wowforeverassistant.assistant_ledger where user_id = v_user_id;
    return jsonb_build_object('email', btrim(p_email), 'credits', v_existing.credits,
      'balance', v_balance, 'reference', p_reference, 'already_applied', true);
  end if;

  insert into wowforeverassistant.assistant_ledger(user_id, kind, credits, reference, metadata)
    values (v_user_id, 'manual', v_credits, p_reference,
      jsonb_build_object('nominalEUR', p_amount_eur, 'costFraction', 0.60,
        'budgetEUR', p_amount_eur * 0.60, 'EURUSD', p_eur_usd,
        'fxDate', p_fx_date, 'creditsPerUSD', p_credits_per_usd));
  select coalesce(sum(credits), 0) into v_balance
    from wowforeverassistant.assistant_ledger where user_id = v_user_id;
  return jsonb_build_object('email', btrim(p_email), 'credits', v_credits,
    'balance', v_balance, 'reference', p_reference, 'already_applied', false);
end $$;

revoke all on function wowforeverassistant.assistant_grant_manual_credits(text, numeric, numeric, date, bigint, text) from public, anon, authenticated;
grant execute on function wowforeverassistant.assistant_grant_manual_credits(text, numeric, numeric, date, bigint, text) to service_role;
