-- Стратегия розыгрыша. До этой миграции разыгрывали по реакциям, это `simple`. Счётчики авторов
-- стратегии `authors` восстанавливаются только по её розыгрышам, поэтому начинаются с нуля.
alter table cinemawatchings add column strategy text not null default 'simple';
alter table cinemawatchings alter column strategy drop default;

-- Авторы, у которых после розыгрыша остались непросмотренные фильмы на всём форуме, под любым
-- тегом. Круг стратегии `authors` заканчивается, когда выбран каждый из них. Список фиксируется в
-- момент розыгрыша, чтобы новые фильмы не меняли прошлые круги.
alter table cinemawatchings add column remaining_authors text[];
alter table cinemawatchings add constraint cinemawatchings_remaining_authors
    check ((strategy = 'authors') = (remaining_authors is not null));
