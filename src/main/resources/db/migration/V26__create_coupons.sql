-- Feature 02 "Coupons" V1 (decided 2026-12-09).
-- V1 assumptions, awaiting stakeholder confirmation:
--   1. Two funders. RESTAURANT coupons are created by the restaurant OWNER and paid by the restaurant.
--      PLATFORM coupons are created by a System Admin, apply only where platform_coupons_enabled is on
--      (admin-only, it depends on the restaurant contract) and are reimbursed by Sibang outside the app
--      from the monthly settlement report (confirmed_at month in Asia/Ho_Chi_Minh).
--   2. Customers claim a rule once into their wallet (issued_coupons). No birthday or automatic issuing.
--   3. A coupon is used only through a reservation: the customer attaches it while the reservation is
--      upcoming, staff confirm it at or after check-in with the bill amount. Only CONFIRMED counts as used.
--   4. Discount types AMOUNT (VND) and PERCENT (1..100, optional max_discount cap). No free-item coupons.
--      Money is whole VND in numeric(18, 2), like V24.
--   5. A coupon's state (AVAILABLE/APPLIED/USED/EXPIRED) is derived, never stored.
--   6. Validity is a timestamptz window [valid_from, valid_until); a reservation qualifies when its
--      starts_at falls inside it.
--   7. An APPLIED redemption is released when its reservation is cancelled, declined, expires, is
--      marked no-show, or moves outside the coupon's validity window.
--   8. Titles are a single text value, no per-locale titles.

alter table restaurant_service_settings
    add column platform_coupons_enabled boolean not null default false;

create table coupon_rules (
    id uuid primary key,
    funded_by varchar(20) not null,
    restaurant_id uuid references restaurants (id) on delete restrict,
    title varchar(120) not null,
    description text,
    discount_type varchar(20) not null,
    discount_value numeric(18, 2) not null,
    max_discount numeric(18, 2),
    min_spend numeric(18, 2),
    valid_from timestamptz not null,
    valid_until timestamptz not null,
    issue_limit integer,
    issued_count integer not null default 0,
    budget numeric(18, 2),
    active boolean not null default true,
    created_by uuid references users (id) on delete set null,
    created_at timestamptz not null default current_timestamp,
    updated_at timestamptz not null default current_timestamp,
    constraint coupon_rules_funded_by_check check (funded_by in ('RESTAURANT', 'PLATFORM')),
    constraint coupon_rules_restaurant_check check (
        (funded_by = 'RESTAURANT' and restaurant_id is not null)
        or (funded_by = 'PLATFORM' and restaurant_id is null)),
    constraint coupon_rules_discount_type_check check (discount_type in ('AMOUNT', 'PERCENT')),
    constraint coupon_rules_discount_value_check check (
        discount_value > 0 and (discount_type <> 'PERCENT' or discount_value between 1 and 100)),
    constraint coupon_rules_max_discount_check check (
        max_discount is null or (max_discount > 0 and discount_type = 'PERCENT')),
    constraint coupon_rules_min_spend_check check (min_spend is null or min_spend > 0),
    constraint coupon_rules_validity_check check (valid_until > valid_from),
    constraint coupon_rules_issue_limit_check check (issue_limit is null or issue_limit > 0),
    constraint coupon_rules_issued_count_check check (
        issued_count >= 0 and (issue_limit is null or issued_count <= issue_limit)),
    constraint coupon_rules_budget_check check (
        budget is null or (budget > 0 and funded_by = 'PLATFORM'))
);

create index coupon_rules_restaurant_idx on coupon_rules (restaurant_id) where restaurant_id is not null;
create index coupon_rules_platform_idx on coupon_rules (funded_by, active);

create table issued_coupons (
    id uuid primary key,
    rule_id uuid not null references coupon_rules (id) on delete restrict,
    user_id uuid not null references users (id) on delete restrict,
    created_at timestamptz not null default current_timestamp,
    constraint issued_coupons_rule_user_unique unique (rule_id, user_id)
);

create index issued_coupons_user_idx on issued_coupons (user_id);

create table coupon_redemptions (
    id uuid primary key,
    issued_coupon_id uuid not null references issued_coupons (id) on delete restrict,
    reservation_id uuid not null references reservations (id) on delete restrict,
    status varchar(20) not null default 'APPLIED',
    bill_amount numeric(18, 2),
    discount_amount numeric(18, 2),
    confirmed_by uuid references users (id) on delete restrict,
    confirmed_at timestamptz,
    release_reason text,
    released_at timestamptz,
    created_at timestamptz not null default current_timestamp,
    constraint coupon_redemptions_status_check check (status in ('APPLIED', 'CONFIRMED', 'RELEASED')),
    constraint coupon_redemptions_amounts_check check (
        (bill_amount is null or bill_amount > 0) and (discount_amount is null or discount_amount >= 0)),
    constraint coupon_redemptions_confirmed_check check (
        status <> 'CONFIRMED'
        or (bill_amount is not null and discount_amount is not null and confirmed_at is not null))
);

-- A coupon is used at most once, and a reservation carries at most one coupon.
create unique index coupon_redemptions_active_coupon_unique
    on coupon_redemptions (issued_coupon_id) where status <> 'RELEASED';
create unique index coupon_redemptions_active_reservation_unique
    on coupon_redemptions (reservation_id) where status <> 'RELEASED';

create index coupon_redemptions_settlement_idx on coupon_redemptions (confirmed_at) where status = 'CONFIRMED';
