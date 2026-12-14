-- Feature 03 "Rewards" V1 (decided 2026-12-14): per-restaurant visit stamps and a yearly birthday coupon.
-- Decided:
--   1. Stamps are per restaurant. The owner sets the goal (number of completed visits) and the reward, which is
--      a RESTAURANT-funded coupon valid 30 days from issue.
--   2. A stamp is earned when a customer's reservation moves to visit_status COMPLETED. Check-in, no-show and
--      cancellation earn nothing; walk-ins without an account earn nothing.
--   3. Customers set their birth date once; only an admin changes it afterwards. The birthday coupon is a
--      PLATFORM coupon (Sibang pays, part of the monthly settlement), issued once per account per year and
--      valid 7 days.
-- Assumptions, awaiting stakeholder confirmation:
--   a. The birthday coupon is valid from 00:00 Asia/Ho_Chi_Minh on the birthday for 7 days; 29 Feb uses 28 Feb
--      in non-leap years.
--   b. No birthday coupon when the birth date was set less than 30 days before that birthday (anti-abuse).
--   c. When the goal is reached the stamp count starts again from 0. Stamps never expire.
--   d. Turning a program off keeps existing stamps but earns no new ones.
-- Reward and birthday coupons are issued from template rules (kind STAMP_REWARD / BIRTHDAY). Templates are never
-- listed or claimable; each issued coupon carries its own validity window and a unique issue_key.

alter table users
    add column birth_date date,
    add column birth_date_set_at timestamptz;

alter table coupon_rules
    add column kind varchar(20) not null default 'STANDARD',
    add constraint coupon_rules_kind_check check (
        kind = 'STANDARD'
        or (kind = 'STAMP_REWARD' and funded_by = 'RESTAURANT')
        or (kind = 'BIRTHDAY' and funded_by = 'PLATFORM'));

create unique index coupon_rules_one_active_birthday on coupon_rules (kind) where kind = 'BIRTHDAY' and active;

alter table issued_coupons
    add column valid_from timestamptz,
    add column valid_until timestamptz,
    add column issue_key varchar(200),
    add constraint issued_coupons_issue_key_unique unique (issue_key),
    add constraint issued_coupons_validity_check check (
        (valid_from is null and valid_until is null)
        or (valid_from is not null and valid_until is not null and valid_until > valid_from)),
    drop constraint issued_coupons_rule_user_unique;

-- A STANDARD coupon is still claimed once per customer; template coupons repeat, keyed by issue_key.
create unique index issued_coupons_rule_user_unique on issued_coupons (rule_id, user_id) where issue_key is null;

create table reward_programs (
    id uuid primary key,
    restaurant_id uuid not null references restaurants (id) on delete restrict,
    goal_visits integer not null,
    reward_rule_id uuid not null references coupon_rules (id) on delete restrict,
    active boolean not null default true,
    created_at timestamptz not null default current_timestamp,
    updated_at timestamptz not null default current_timestamp,
    constraint reward_programs_restaurant_unique unique (restaurant_id),
    constraint reward_programs_goal_check check (goal_visits between 2 and 20)
);

create table reward_stamps (
    id uuid primary key,
    program_id uuid not null references reward_programs (id) on delete restrict,
    user_id uuid not null references users (id) on delete restrict,
    reservation_id uuid not null references reservations (id) on delete restrict,
    delta smallint not null,
    -- Number of rewards already issued to this customer by this program when the stamp was earned.
    cycle integer not null,
    completion_event_key varchar(100) not null,
    created_at timestamptz not null default current_timestamp,
    constraint reward_stamps_delta_check check (delta in (1, -1)),
    constraint reward_stamps_cycle_check check (cycle >= 0),
    constraint reward_stamps_event_key_unique unique (completion_event_key)
);

create index reward_stamps_user_program_idx on reward_stamps (user_id, program_id, cycle);
