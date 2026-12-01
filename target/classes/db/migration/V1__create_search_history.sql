create table search_history (
    id bigint generated always as identity primary key,
    vin char(17) not null,
    searched_at timestamptz not null,
    sales_status varchar(16) not null,
    service_status varchar(16) not null,
    document_count integer not null,
    constraint search_history_vin_format
        check (vin ~ '^[A-HJ-NPR-Z0-9]{17}$'),
    constraint search_history_sales_status
        check (sales_status in ('SUCCESS', 'FAILED', 'TIMED_OUT')),
    constraint search_history_service_status
        check (service_status in ('SUCCESS', 'FAILED', 'TIMED_OUT')),
    constraint search_history_document_count_non_negative
        check (document_count >= 0),
    constraint search_history_count_requires_success
        check (
            sales_status = 'SUCCESS'
            or service_status = 'SUCCESS'
            or document_count = 0
        )
);

create index search_history_vin_searched_at_idx
    on search_history (vin, searched_at desc);
