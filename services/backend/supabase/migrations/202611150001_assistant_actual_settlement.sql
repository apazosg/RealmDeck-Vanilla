create or replace function wowforeverassistant.assistant_request_complete(p_user uuid, p_request_id uuid, p_attempt_id uuid, p_actual bigint, p_response jsonb)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare v_row wowforeverassistant.assistant_requests%rowtype; v_balance bigint; v_reserved bigint; v_response jsonb;
begin
  perform pg_advisory_xact_lock(hashtextextended(p_user::text, 0));
  select * into v_row from wowforeverassistant.assistant_requests where user_id = p_user and request_id = p_request_id for update;
  if not found then raise exception 'request-not-found'; end if;
  if v_row.status = 'completed' then return v_row.response; end if;
  if v_row.status <> 'started' or v_row.attempt_id <> p_attempt_id or p_actual < 0 then raise exception 'request-not-active'; end if;
  select coalesce(sum(credits), 0) into v_balance from wowforeverassistant.assistant_ledger where user_id = p_user;
  select coalesce(sum(reserved), 0) into v_reserved from wowforeverassistant.assistant_requests where user_id = p_user and status = 'started' and updated_at > now() - interval '15 minutes' and request_id <> p_request_id;
  if v_balance - v_reserved < p_actual then raise exception 'insufficient-credits'; end if;
  if p_actual > 0 then insert into wowforeverassistant.assistant_ledger(user_id, kind, credits, reference) values (p_user, 'usage', -p_actual, p_user::text || ':' || p_request_id::text); end if;
  v_response := p_response || jsonb_build_object('balance', v_balance - p_actual);
  update wowforeverassistant.assistant_requests set status = 'completed', actual = p_actual, response = v_response, updated_at = now() where user_id = p_user and request_id = p_request_id;
  return v_response;
end $$;
