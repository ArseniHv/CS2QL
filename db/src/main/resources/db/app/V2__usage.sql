-- Usage counts (Milestone 8): how many queries and permalink views a day, and roughly how many visitors.
-- Nothing here identifies a person. There are no IP addresses, user agents, cookies or query texts; a query is
-- known only by the hash of its canonical form, which permalinks already publish. Visitors are counted in the
-- API's memory with a salted hash whose salt changes every day and is never stored (docs/api.md, "Usage counts").

CREATE TABLE usage_daily (
    day         date    NOT NULL,
    kind        text    NOT NULL CHECK (kind IN ('query', 'permalink')),
    dataset     text    NOT NULL,                                 -- schema of the dataset version
    query_hash  text    NOT NULL CHECK (query_hash ~ '^([0-9a-f]{64})?$'),  -- empty when the query didn't compile
    ok          boolean NOT NULL,                                 -- false: the query had errors
    n           bigint  NOT NULL,
    PRIMARY KEY (day, kind, dataset, query_hash, ok)
);

CREATE TABLE visitors_daily (
    day       date   PRIMARY KEY,
    visitors  bigint NOT NULL  -- distinct (address, user agent) pairs seen that day; approximate, see above
);
