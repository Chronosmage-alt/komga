alter table LIBRARY add column MERGE_DUPLICATE_SERIES boolean not null default 0;
alter table LIBRARY add column MERGE_SOURCE_PRIORITY varchar not null default '';
alter table LIBRARY add column MERGE_SERIES_RULES varchar not null default '';

-- Disposable projections. No foreign keys back into the physical catalog.
create table MERGE_DIRTY (LIBRARY_ID varchar primary key);
create table MERGE_SERIES (
    MEMBER varchar primary key, ROOT_ID varchar not null, LIBRARY_ID varchar not null,
    CHAPTERS int not null, UPDATED datetime not null
);
create index merge_series_library on MERGE_SERIES(LIBRARY_ID);
create table MERGE_BOOK (
    MEMBER varchar primary key, WINNER varchar not null, ROOT_ID varchar not null,
    LIBRARY_ID varchar not null, POSITION int not null, DISPLAY_NUMBER varchar
);
create index merge_book_library on MERGE_BOOK(LIBRARY_ID);
create index merge_book_root on MERGE_BOOK(ROOT_ID, POSITION);
create index merge_book_winner on MERGE_BOOK(WINNER);

create trigger merge_settings after update of MERGE_DUPLICATE_SERIES, MERGE_SOURCE_PRIORITY, MERGE_SERIES_RULES on LIBRARY
when old.MERGE_DUPLICATE_SERIES or new.MERGE_DUPLICATE_SERIES
begin
    insert or ignore into MERGE_DIRTY values (new.ID);
end;
create trigger merge_removed after delete on LIBRARY
begin
    delete from MERGE_SERIES where LIBRARY_ID = old.ID;
    delete from MERGE_BOOK where LIBRARY_ID = old.ID;
    delete from MERGE_DIRTY where LIBRARY_ID = old.ID;
end;
create trigger merge_series_insert after insert on SERIES
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = new.LIBRARY_ID
    on conflict do nothing;
end;
create trigger merge_series_update after update on SERIES
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = new.LIBRARY_ID
    on conflict do nothing;
end;
create trigger merge_series_delete after delete on SERIES
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = old.LIBRARY_ID
    on conflict do nothing;
end;
create trigger merge_book_insert after insert on BOOK
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = new.LIBRARY_ID
    on conflict do nothing;
end;
create trigger merge_book_update after update on BOOK
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = new.LIBRARY_ID
    on conflict do nothing;
end;
create trigger merge_book_delete after delete on BOOK
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = old.LIBRARY_ID
    on conflict do nothing;
end;
create trigger merge_book_metadata_insert after insert on BOOK_METADATA
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = (select LIBRARY_ID from BOOK where ID = new.BOOK_ID)
    on conflict do nothing;
end;
create trigger merge_book_metadata_update after update on BOOK_METADATA
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = (select LIBRARY_ID from BOOK where ID = new.BOOK_ID)
    on conflict do nothing;
end;
create trigger merge_book_metadata_delete after delete on BOOK_METADATA
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = (select LIBRARY_ID from BOOK where ID = old.BOOK_ID)
    on conflict do nothing;
end;
create trigger merge_series_metadata_insert after insert on SERIES_METADATA
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = (select LIBRARY_ID from SERIES where ID = new.SERIES_ID)
    on conflict do nothing;
end;
create trigger merge_series_metadata_update after update on SERIES_METADATA
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = (select LIBRARY_ID from SERIES where ID = new.SERIES_ID)
    on conflict do nothing;
end;
create trigger merge_series_metadata_delete after delete on SERIES_METADATA
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = (select LIBRARY_ID from SERIES where ID = old.SERIES_ID)
    on conflict do nothing;
end;
create trigger merge_series_metadata_sharing_insert after insert on SERIES_METADATA_SHARING
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = (select LIBRARY_ID from SERIES where ID = new.SERIES_ID)
    on conflict do nothing;
end;
create trigger merge_series_metadata_sharing_update after update on SERIES_METADATA_SHARING
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = (select LIBRARY_ID from SERIES where ID = new.SERIES_ID)
    on conflict do nothing;
end;
create trigger merge_series_metadata_sharing_delete after delete on SERIES_METADATA_SHARING
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = (select LIBRARY_ID from SERIES where ID = old.SERIES_ID)
    on conflict do nothing;
end;
create trigger merge_media_insert after insert on MEDIA
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = (select LIBRARY_ID from BOOK where ID = new.BOOK_ID)
    on conflict do nothing;
end;
create trigger merge_media_update after update on MEDIA
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = (select LIBRARY_ID from BOOK where ID = new.BOOK_ID)
    on conflict do nothing;
end;
create trigger merge_media_delete after delete on MEDIA
begin
    insert into MERGE_DIRTY select ID from LIBRARY where MERGE_DUPLICATE_SERIES and ID = (select LIBRARY_ID from BOOK where ID = old.BOOK_ID)
    on conflict do nothing;
end;

-- Resolve each user's latest progress independently without rewriting history.
create view MERGE_PROGRESS as
select * from (
    select b.ROOT_ID, b.WINNER, r.BOOK_ID, r.USER_ID, r.COMPLETED, r.READ_DATE, r.LAST_MODIFIED_DATE,
           row_number() over (partition by b.WINNER, r.USER_ID order by r.LAST_MODIFIED_DATE desc, r.BOOK_ID = b.WINNER desc, r.BOOK_ID) as RN
    from MERGE_BOOK b join READ_PROGRESS r on r.BOOK_ID = b.MEMBER
) where RN = 1;

create view MERGE_SERIES_PROGRESS as
select SERIES_ID, USER_ID, READ_COUNT, IN_PROGRESS_COUNT, MOST_RECENT_READ_DATE, LAST_MODIFIED_DATE
from READ_PROGRESS_SERIES where SERIES_ID not in (select MEMBER from MERGE_SERIES)
union all
select ROOT_ID, USER_ID, sum(COMPLETED = 1), sum(COMPLETED = 0), max(READ_DATE), max(LAST_MODIFIED_DATE)
from MERGE_PROGRESS group by ROOT_ID, USER_ID;
