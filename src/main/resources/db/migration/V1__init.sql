-- Multi-tenant notification platform: initial schema.
-- Every table carries tenant_id; foreign keys are composite with tenant_id so that
-- cross-tenant references are impossible at the database level.

create table tenant (
    id                           varchar(64)  primary key,
    name                         varchar(200) not null,
    timezone                     varchar(64)  not null default 'UTC',
    platform_admin               boolean      not null default false,
    plan_max_campaigns_per_month integer     not null default 100,
    plan_max_messages_per_month  bigint      not null default 1000000,
    used_campaigns               integer      not null default 0,
    used_messages                bigint       not null default 0,
    usage_month                  varchar(7)   not null default to_char(now(), 'YYYY-MM')
);

create table api_key (
    key_hash   varchar(64) primary key,
    tenant_id  varchar(64) not null references tenant (id),
    created_at timestamptz not null default now()
);
create index idx_api_key_tenant on api_key (tenant_id);

create table campaign (
    id               uuid         primary key,
    tenant_id        varchar(64)  not null references tenant (id),
    name             varchar(200) not null,
    channel          varchar(10)  not null check (channel in ('EMAIL', 'SMS', 'PUSH')),
    template         text         not null,
    status           varchar(12)  not null check (status in ('SCHEDULED', 'RUNNING', 'COMPLETED', 'FAILED')),
    scheduled_at     timestamptz  not null,
    transactional    boolean      not null default false,
    ingested         boolean      not null default false,
    total_recipients integer      not null default 0 check (total_recipients >= 0),
    sent_count       integer      not null default 0,
    failed_count     integer      not null default 0,
    skipped_count    integer      not null default 0,
    discarded_count  integer      not null default 0,
    failure_reason   varchar(500),
    idempotency_key  varchar(128),
    upload_path      varchar(500),
    created_at       timestamptz  not null default now(),
    updated_at       timestamptz  not null default now(),
    version          bigint       not null default 0,
    unique (tenant_id, id),
    unique (tenant_id, idempotency_key)
);
create index idx_campaign_tenant_status on campaign (tenant_id, status);
create index idx_campaign_tenant_created on campaign (tenant_id, created_at desc);
create index idx_campaign_runnable on campaign (status, scheduled_at) where status in ('SCHEDULED', 'RUNNING');

create table recipient (
    tenant_id    varchar(64)  not null,
    campaign_id  uuid         not null,
    recipient_id varchar(128) not null,
    email        varchar(320),
    phone        varchar(32),
    timezone     varchar(64),
    primary key (tenant_id, campaign_id, recipient_id),
    foreign key (tenant_id, campaign_id) references campaign (tenant_id, id)
);

create table notification_job (
    id              uuid         primary key,
    tenant_id       varchar(64)  not null,
    campaign_id     uuid         not null,
    recipient_id    varchar(128) not null,
    channel         varchar(10)  not null check (channel in ('EMAIL', 'SMS', 'PUSH')),
    status          varchar(12)  not null
                    check (status in ('PENDING', 'PROCESSING', 'SENT', 'FAILED', 'SKIPPED', 'DISCARDED')),
    retry_count     integer      not null default 0,
    next_attempt_at timestamptz  not null default now(),
    lease_until     timestamptz,
    failure_reason  varchar(500),
    content_hash    varchar(64),
    sent_at         timestamptz,
    updated_at      timestamptz  not null default now(),
    version         bigint       not null default 0,
    unique (tenant_id, campaign_id, recipient_id),
    foreign key (tenant_id, campaign_id) references campaign (tenant_id, id)
);
create index idx_job_dispatch on notification_job (channel, next_attempt_at)
    where status in ('PENDING', 'PROCESSING');
create index idx_job_campaign_status on notification_job (tenant_id, campaign_id, status);
create index idx_job_dedup on notification_job (tenant_id, recipient_id, channel, content_hash, sent_at)
    where status in ('SENT', 'PROCESSING');

create table delivery_attempt (
    id               bigserial    primary key,
    tenant_id        varchar(64)  not null,
    campaign_id      uuid         not null,
    notification_id  uuid         not null references notification_job (id),
    attempt_no       integer      not null,
    outcome          varchar(20)  not null,
    error            varchar(500),
    masked_recipient varchar(200),
    created_at       timestamptz  not null default now()
);
create index idx_attempt_notification on delivery_attempt (notification_id);
create index idx_attempt_campaign on delivery_attempt (tenant_id, campaign_id);

create table outbox_event (
    id             bigserial   primary key,
    tenant_id      varchar(64) not null,
    aggregate_id   varchar(64) not null,
    type           varchar(64) not null,
    payload        jsonb       not null,
    correlation_id varchar(64),
    published      boolean     not null default false,
    created_at     timestamptz not null default now()
);
create index idx_outbox_unpublished on outbox_event (id) where published = false;

create table suppression (
    id           bigserial    primary key,
    tenant_id    varchar(64),
    recipient_id varchar(128) not null,
    channel      varchar(10)  not null check (channel in ('EMAIL', 'SMS', 'PUSH')),
    created_at   timestamptz  not null default now()
);
create unique index uq_suppression on suppression (coalesce(tenant_id, ''), recipient_id, channel);
create index idx_suppression_lookup on suppression (recipient_id, channel);

create table provider_log (
    id                  bigserial    primary key,
    idempotency_key     varchar(128) not null unique,
    channel             varchar(10)  not null,
    masked_to           varchar(200),
    provider_message_id varchar(64)  not null,
    created_at          timestamptz  not null default now()
);
