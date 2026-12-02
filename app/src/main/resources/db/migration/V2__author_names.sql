-- Username автора поста. Заполняется синхронизацией форума, она идёт сразу после миграций на
-- старте бота. До неё и у постов, пропавших с форума раньше этой миграции, username пуст.
alter table movies add column author_name text not null default '';
alter table movies alter column author_name drop default;
