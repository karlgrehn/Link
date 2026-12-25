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

-- Gemeinsame Sitzung: ein verschlüsselter Stand, den alle mit dem Schlüssel laufend ändern. rev zählt jede Änderung,
-- tok ist der Fingerabdruck des Zugangs, touched_at der letzte Gebrauch (danach richtet sich die Frist).
create table if not exists rooms (
  id text primary key,
  tok text not null,
  blob text not null,
  rev integer not null default 1,
  created_at timestamptz not null default now(),
  touched_at timestamptz not null default now()
);
create index if not exists rooms_touched on rooms (touched_at);
create table if not exists room_files (
  room_id text not null references rooms (id) on delete cascade,
  fid text not null,
  bytes bigint not null,
  primary key (room_id, fid)
);
create table if not exists room_phrases (
  lookup text primary key,
  room_id text not null references rooms (id) on delete cascade,
  wrapped text not null
);
create index if not exists room_phrases_room on room_phrases (room_id);
-- Wie viele Geräte einer Sitzung an welcher Server-Instanz hängen. Verfällt von selbst, wenn eine Instanz verschwindet.
create table if not exists room_here (
  room_id text not null references rooms (id) on delete cascade,
  inst text not null,
  n int not null,
  until timestamptz not null,
  primary key (room_id, inst)
);
