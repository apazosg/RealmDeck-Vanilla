create or replace function wowforeverassistant.assistant_account(p_user uuid)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare v_balance bigint;
begin
  perform pg_advisory_xact_lock(hashtextextended(p_user::text, 0));
  if not exists (select 1 from auth.users where id = p_user) then raise exception 'unauthenticated'; end if;
  select coalesce(sum(credits), 0) into v_balance from wowforeverassistant.assistant_ledger where user_id = p_user;
  return jsonb_build_object(
    'balance', v_balance,
    'ledger', coalesce((
      select jsonb_agg(jsonb_build_object(
        'id', id, 'kind', kind, 'credits', credits, 'createdAt', created_at,
        'nominalEUR', case when kind in ('manual', 'welcome') then metadata->>'nominalEUR' end
      ) order by created_at desc)
      from wowforeverassistant.assistant_ledger where user_id = p_user
    ), '[]'::jsonb)
  );
end $$;
