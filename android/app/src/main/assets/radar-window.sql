-- Inclusive wall-clock window, source, optional session, point limit, minimum dBm.
WITH local_classes(kind) AS (
    VALUES ('advertisement'), ('fresh'), ('dwell'), ('platform_update'), ('classic_response')
), marked AS (
    SELECT identity, t, signal,
           CASE WHEN (?3 = 'All' OR src = ?3)
                     AND signal IS NOT NULL AND category IN local_classes THEN 1 ELSE 0 END AS ok
    FROM observation
    WHERE t BETWEEN ?1 AND ?2 AND (?4 = '' OR sid = ?4)
), grouped AS (
    SELECT identity, count(*) AS received,
           sum(CASE WHEN ok=1 AND signal >= CAST(?6 AS REAL) THEN 1 ELSE 0 END) AS accepted,
           max(CASE WHEN ok=1 THEN t END) AS last_match
    FROM marked GROUP BY identity
), picked AS (
    SELECT g.*, o.rowid AS rid,
           CASE WHEN o.signal >= CAST(?6 AS REAL) THEN g.last_match END AS visible_at
    FROM grouped g LEFT JOIN observation o ON o.rowid=(
        SELECT b.rowid FROM observation b WHERE b.identity=g.identity AND b.t=g.last_match
              AND (?4 = '' OR b.sid = ?4) AND b.signal IS NOT NULL AND b.category IN local_classes
        ORDER BY b.rowid DESC LIMIT 1
    )
), limited AS (
    SELECT identity, visible_at, rid, sum(received) OVER () AS received_rows,
           sum(accepted) OVER () AS accepted_rows, count(visible_at) OVER () AS eligible_ids
    FROM picked ORDER BY visible_at DESC, identity LIMIT ?5
)
SELECT g.received_rows, g.accepted_rows, g.eligible_ids, o.row,
       (SELECT min(a.t) FROM observation a WHERE a.identity=o.identity) AS first_seen,
       coalesce(note.label, '') AS label
FROM limited g
LEFT JOIN observation o ON g.visible_at IS NOT NULL AND o.rowid=g.rid
LEFT JOIN identity_note note ON note.identity=o.identity
ORDER BY g.visible_at DESC, g.identity
