-- Feature 06 "Community" V1 (decided 2026-12-15): restaurant news and offers.
-- Decided: only System Admin writes posts; no owner authoring and no review step. Comments and likes are V2.
-- Assumptions, awaiting stakeholder confirmation:
--   a. Published posts are public; reading needs no sign-in.
--   b. Following a restaurant is the existing customer favorite. No notification is sent when a post is published.
--   c. Title and body are a single plain-text value, no per-locale text. Images are given by URL.
--   d. Posts are hidden, never deleted.
-- "Scheduled" is not a status: it is a PUBLISHED post whose publish_at is still ahead.

create table community_posts (
    id uuid primary key,
    restaurant_id uuid not null references restaurants (id) on delete restrict,
    created_by uuid references users (id) on delete set null,
    type varchar(20) not null,
    status varchar(20) not null default 'DRAFT',
    title varchar(200) not null,
    body varchar(2000) not null,
    image_url varchar(2000),
    action varchar(20) not null default 'NONE',
    coupon_rule_id uuid references coupon_rules (id) on delete restrict,
    publish_at timestamptz,
    created_at timestamptz not null default current_timestamp,
    updated_at timestamptz not null default current_timestamp,
    constraint community_posts_type_check check (type in ('NEWS', 'OFFER')),
    constraint community_posts_status_check check (status in ('DRAFT', 'PUBLISHED', 'HIDDEN')),
    constraint community_posts_action_check check (action in ('NONE', 'MENU', 'COUPON')),
    constraint community_posts_coupon_check check ((action = 'COUPON') = (coupon_rule_id is not null)),
    constraint community_posts_publish_at_check check ((status = 'DRAFT') = (publish_at is null))
);

create index community_posts_public_idx on community_posts (restaurant_id, publish_at desc) where status = 'PUBLISHED';
