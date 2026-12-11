-- Waitlist follow-up: optional guest name typed on the venue tablet (PHONE registrations only; members show
-- their account name), and the walk-in reservation that Seat creates so the party reaches today's reservations.
alter table waitlist_entries
    add column guest_name varchar(120),
    add column reservation_id uuid references reservations (id) on delete restrict;

create unique index waitlist_entries_reservation_unique
    on waitlist_entries (reservation_id) where reservation_id is not null;
