create table wowforeverassistant.kofi_donations (
  message_id text primary key,
  kofi_transaction_id text not null,
  email text not null,
  amount numeric not null check (amount > 0),
  currency text not null,
  occurred_at timestamptz not null,
  received_at timestamptz not null default now()
);

alter table wowforeverassistant.kofi_donations enable row level security;
revoke all on table wowforeverassistant.kofi_donations from public, anon, authenticated, service_role;
grant select, insert on table wowforeverassistant.kofi_donations to service_role;

notify pgrst, 'reload schema';
