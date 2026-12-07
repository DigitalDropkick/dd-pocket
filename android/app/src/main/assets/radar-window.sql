-- Inclusive wall-clock window, source, optional session, point limit, minimum dBm.
WITH local_classes(kind) AS (
    VALUES ('advertisement'), ('fresh'), ('beacon'), ('platform_update'), ('classic_response')
), marked AS (
    SELECT identity, t, signal,
           CASE WHEN (?3 = 'All' OR src = ?3 OR instr(?3,'|' || src || '|') > 0)
                     AND signal IS NOT NULL AND category IN local_classes THEN 1 ELSE 0 END AS ok
    FROM observation
    WHERE t BETWEEN ?1 AND ?2 AND (?4 = '' OR sid = ?4)
), grouped AS (
    SELECT identity, count(*) AS received,
           sum(CASE WHEN ok=1 AND signal >= CAST(?6 AS REAL) THEN 1 ELSE 0 END) AS accepted,
           max(CASE WHEN ok=1 THEN t END) AS last_match
    FROM marked GROUP BY identity
), picked AS (
    SELECT g.*, o.rowid AS rid, o.src, substr(g.identity,length(o.src)+2) AS address_tail,
           CASE WHEN o.signal >= CAST(?6 AS REAL) THEN g.last_match END AS visible_at
    FROM grouped g LEFT JOIN observation o ON o.rowid=(
        SELECT b.rowid FROM observation b WHERE b.identity=g.identity AND b.t=g.last_match
              AND (?4 = '' OR b.sid = ?4) AND b.signal IS NOT NULL AND b.category IN local_classes
        ORDER BY b.rowid DESC LIMIT 1
    )
), keyed AS (
    SELECT p.*,
           CASE src WHEN 'Bluetooth LE' THEN 'ble' WHEN 'Android Wi-Fi' THEN 'wifi'
                    WHEN 'Native Wi-Fi' THEN 'wifi' WHEN 'LoRa' THEN 'lora'
                    WHEN 'Bluetooth Classic' THEN 'classic' END AS protocol,
           upper(substr(address_tail, 1, instr(address_tail || '|','|')-1)) AS addr
    FROM picked p
), classified AS (
    SELECT p.*,
           CASE WHEN d.name IS NOT NULL THEN 'disputed'
                WHEN i.confidence IN ('verified','probable') THEN i.confidence
                WHEN f.addr IS NOT NULL OR length(n.label)>0 THEN 'familiar'
                ELSE 'unclassified' END AS rank,
           CASE WHEN d.name IS NULL THEN coalesce(a.name,'') ELSE '' END AS friendly, coalesce(i.hostname,'') AS hostname,
           coalesce(f.relationship,'') AS relationship, coalesce(f.label,'') AS operator_label
    FROM keyed p
    LEFT JOIN asset_identity i ON i.protocol=p.protocol AND i.addr=p.addr
    LEFT JOIN receipt d ON d.name='inventory-dispute/' || i.protocol || '/' || i.addr || '/' || i.asset_id
    LEFT JOIN familiar_identity f ON f.protocol=p.protocol AND f.addr=p.addr
    LEFT JOIN identity_note n ON n.identity=p.identity
    LEFT JOIN asset a ON a.id=i.asset_id AND i.confidence IN ('verified','probable')
), matched AS (
    SELECT c.*, (?7='All' OR ?7=rank OR (?7='Hide verified equipment' AND rank<>'verified') OR (?7='known' AND rank IN ('verified','probable'))) AS matches FROM classified c
), limited AS (
    SELECT identity, CASE WHEN matches THEN visible_at END AS show_time, rid, rank, friendly, hostname, relationship, operator_label,
           sum(received) OVER () AS received_rows,
           sum(CASE WHEN matches THEN accepted ELSE 0 END) OVER () AS accepted_rows,
           count(CASE WHEN matches THEN visible_at END) OVER () AS eligible_ids
    FROM matched ORDER BY show_time DESC, identity LIMIT ?5
)
SELECT g.received_rows, g.accepted_rows, g.eligible_ids, o.row,
       (SELECT min(a.t) FROM observation a WHERE a.identity=o.identity) AS first_seen,
       coalesce(nullif(g.operator_label,''),note.label,'') AS label, g.rank, g.friendly, g.hostname, g.relationship
FROM limited g
LEFT JOIN observation o ON g.show_time IS NOT NULL AND o.rowid=g.rid
LEFT JOIN identity_note note ON note.identity=o.identity
ORDER BY g.show_time DESC, g.identity
