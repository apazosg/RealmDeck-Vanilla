-- El backend recupera la respuesta padre por usuario y petición para continuar el turno.
grant select (user_id, request_id, status, response)
    on table wowforeverassistant.assistant_requests to service_role;
