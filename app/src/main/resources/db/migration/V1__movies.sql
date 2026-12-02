-- id Discord хранятся строками, как их отдаёт API: в коде они тоже строки.

-- Посты форума с фильмами на момент последней синхронизации. Строки не удаляются: на пост,
-- пропавший с форума, ссылается история, поэтому он только помечается removed_at.
create table movies (
    thread_id  text primary key,
    title      text not null,
    author_id  text not null,
    tag_ids    text[] not null,
    reactions  integer not null,
    synced_at  timestamptz not null default now(),
    removed_at timestamptz
);

-- Киновочинги: фильм выбран, тег его треда заменён.
create table cinemawatchings (
    id        bigint generated always as identity primary key,
    drawn_at  timestamptz not null default now(),
    tag_id    text not null,
    thread_id text not null references movies
);

-- Все кандидаты каждого розыгрыша, выбранный тоже, с реакциями и шансом на момент розыгрыша.
create table cinemawatching_candidates (
    cinemawatching_id bigint not null references cinemawatchings,
    thread_id         text not null references movies,
    reactions         integer not null,
    chance            double precision not null,
    primary key (cinemawatching_id, thread_id)
);
