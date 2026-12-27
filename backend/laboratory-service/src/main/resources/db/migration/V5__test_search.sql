-- What a doctor and a collector need to know about a test, and searching for one.
ALTER TABLE lab_test_catalog ADD COLUMN description VARCHAR(500);
ALTER TABLE lab_test_catalog ADD COLUMN container VARCHAR(160);
ALTER TABLE lab_test_catalog ADD COLUMN collection_instructions VARCHAR(500);
ALTER TABLE lab_test_catalog ADD COLUMN method VARCHAR(160);
ALTER TABLE lab_test_catalog ADD COLUMN loinc_code VARCHAR(10);
ALTER TABLE lab_analytes ADD COLUMN loinc_code VARCHAR(10);

-- A trusted extension since PostgreSQL 13: the database's owner may create it.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- Case, punctuation and British or American spelling make no difference to a search.
CREATE FUNCTION lab_search_text(t TEXT) RETURNS TEXT AS $$
    SELECT trim(replace(replace(replace(replace(replace(replace(
        regexp_replace(lower(t), '[^[:alnum:]]+', ' ', 'g'),
        'haem', 'hem'), 'aem', 'em'), 'faec', 'fec'), 'oestr', 'estr'), 'leuco', 'leuko'), 'oede', 'ede'))
$$ LANGUAGE sql IMMUTABLE;

-- Everything a test can be found by.
CREATE TABLE lab_test_terms (
    test_id         UUID         NOT NULL REFERENCES lab_test_catalog (id) ON DELETE CASCADE,
    organization_id UUID         NOT NULL,
    kind            VARCHAR(10)  NOT NULL,
    position        INTEGER      NOT NULL,
    label           VARCHAR(255) NOT NULL,
    term            TEXT GENERATED ALWAYS AS (lab_search_text(label)) STORED,
    PRIMARY KEY (test_id, kind, position),
    CONSTRAINT chk_term_kind CHECK (kind IN ('NAME', 'CODE', 'LOINC', 'SYNONYM', 'ANALYTE', 'GROUP'))
);
CREATE INDEX idx_lab_terms_trgm ON lab_test_terms USING GIN (term gin_trgm_ops);
CREATE INDEX idx_lab_terms_org ON lab_test_terms (organization_id);

-- Every term but the synonyms follows from the catalogue; called after each change to a test.
CREATE FUNCTION lab_index_test(id UUID) RETURNS VOID AS $$
    DELETE FROM lab_test_terms WHERE test_id = $1 AND kind <> 'SYNONYM';
    INSERT INTO lab_test_terms (test_id, organization_id, kind, position, label)
    SELECT t.id, t.organization_id, v.kind, v.position, v.label
    FROM lab_test_catalog t CROSS JOIN LATERAL (VALUES
        ('NAME', 0, t.name), ('CODE', 0, t.code), ('LOINC', 0, t.loinc_code),
        ('GROUP', 0, t.department), ('GROUP', 1, t.specimen_type)) v (kind, position, label)
    WHERE t.id = $1 AND v.label IS NOT NULL
    UNION ALL
    SELECT a.test_id, a.organization_id, 'ANALYTE', a.position * 2, a.name FROM lab_analytes a WHERE a.test_id = $1
    UNION ALL
    SELECT a.test_id, a.organization_id, 'ANALYTE', a.position * 2 + 1, a.code FROM lab_analytes a WHERE a.test_id = $1;
$$ LANGUAGE sql;
SELECT lab_index_test(id) FROM lab_test_catalog;

-- Each person's own favourites.
CREATE TABLE lab_test_favourites (
    user_id         UUID        NOT NULL,
    test_id         UUID        NOT NULL REFERENCES lab_test_catalog (id) ON DELETE CASCADE,
    organization_id UUID        NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (user_id, test_id)
);
CREATE INDEX idx_lab_orders_by_clinician ON lab_orders (organization_id, ordering_clinician_id, ordered_at DESC);

-- What the doctor wrote for the laboratory, which until now stayed with the clinical order.
ALTER TABLE lab_orders ADD COLUMN clinical_indication VARCHAR(500);
ALTER TABLE lab_orders ADD COLUMN instructions VARCHAR(500);
