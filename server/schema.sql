create table if not exists messages (
  id bigserial primary key,
  channel text not null,
  sender text not null,
  blob text not null,
  created_at timestamptz not null default now()
);
create index if not exists messages_channel_id on messages (channel, id);

create table if not exists accounts (
  sub text primary key,
  key text not null,
  created_at timestamptz not null default now()
);
create table if not exists drops (
  id text primary key,
  blob text not null,
  created_at timestamptz not null default now()
);

-- Teilen ohne Konto: Dateien liegen verschlüsselt im privaten Bucket "drops" (Schlüssel: <drop-id>/<nr>).
alter table drops add column if not exists sizes bigint[] not null default '{}';
alter table drops add column if not exists bytes bigint not null default 0;
alter table drops add column if not exists del text;
create index if not exists drops_created on drops (created_at);
-- Merksatz: der Server kennt nur einen Fingerabdruck (nach PBKDF2) und den damit verpackten Schlüssel.
create table if not exists phrases (
  lookup text primary key,
  drop_id text not null references drops (id) on delete cascade,
  wrapped text not null
);
create index if not exists phrases_drop on phrases (drop_id);
