create table if not exists messages (
  id bigserial primary key,
  channel text not null,
  sender text not null,
  blob text not null,
  created_at timestamptz not null default now()
);
create index if not exists messages_channel_id on messages (channel, id);
