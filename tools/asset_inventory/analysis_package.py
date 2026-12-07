#!/usr/bin/env python3
"""Build and verify an owner-private, local-only inventory analysis ZIP from reviewed inputs."""
import argparse
import hashlib
import html
import json
import os
import re
import tempfile
import zipfile
from collections import Counter, defaultdict
from pathlib import Path


def digest(data):
    return hashlib.sha256(data).hexdigest()


def encoded(value):
    return (json.dumps(value, ensure_ascii=False, indent=2, sort_keys=True, allow_nan=False) + "\n").encode()


def checked_members(folder, names):
    entries = {}
    for line in (folder / 'SHA256SUMS').read_text().splitlines():
        match = re.fullmatch(r'([0-9a-f]{64})  ([A-Za-z0-9_.-]+)', line)
        if not match or match[2] in entries:
            raise ValueError("Malformed or duplicate source manifest entry")
        entries[match[2]] = match[1]
    data = {}
    for name in names:
        path = folder / name
        if path.is_symlink() or not path.is_file():
            raise ValueError(f"Missing regular source file: {name}")
        data[name] = path.read_bytes()
        if digest(data[name]) != entries.get(name):
            raise ValueError(f"Source checksum mismatch: {name}")
    return data


def select(record, fields):
    return {key: record[key] for key in fields.split() if key in record}


def evidence(assets, journal, conflicts, dates=None):
    disputed = {(r['asset_id'], r['role'], r['address']) for r in conflicts if 'asset_id' in r}
    index = defaultdict(list)
    totals = defaultdict(Counter)
    days = Counter()
    for row in journal:
        key = (row['role'], row['address'])
        index[key].append(row)
        totals[row['source']][row['category']] += row['rows']
        days[row['day']] += row['rows']
    groups = Counter()
    matches = []
    owners = set()
    for asset in assets:
        for item in asset['identities']:
            role, addr = item['protocol'], item['address']
            if (role, addr) in owners:
                raise ValueError("Multiple assignments for one typed identity in reviewed registry")
            owners.add((role, addr))
            kind = 'disputed' if (asset['id'], role, addr) in disputed else item['confidence']
            records = index.get((role, addr), [])
            rows = sum(r['rows'] for r in records)
            if rows != item['journal_rows']:
                raise ValueError("Historical journal and scoped registry totals disagree")
            groups[kind] += rows
            if rows:
                matches.append(dict(asset=asset['name'], asset_id=asset['id'], role=role, address=addr,
                                    classification=kind, rows=rows, readings=[
                    select(r, 'source category day rows samples first last rssi_rows rssi_sum_dbm rssi_min_dbm rssi_max_dbm')
                    for r in records]))
    report = {'journal_rows': sum(days.values()), 'by_utc_day': days, 'by_source_category': totals,
            'exact_rows_by_assignment': groups, 'rows_without_scoped_assignment': sum(days.values()) - sum(groups.values()),
            'matches': matches}
    # Original export totals also count events with no radio address or a source with no typed role.
    if dates:
        if not isinstance(dates, dict) or any(type(n) is not int or n < 0 for n in dates.values()):
            raise ValueError('Invalid authoritative export date counts')
        for day, n in report['by_utc_day'].items():
            if type(dates.get(day)) is not int or dates[day] < n:
                raise ValueError("Address-index rows exceed authoritative export date counts")
        total = sum(dates.values())
        report['rows_without_radio_index'] = total - report['journal_rows']
        report['rows_without_scoped_assignment'] += report['rows_without_radio_index']
        report['journal_rows'], report['by_utc_day'] = total, dates
    else:
        report['row_count_scope'] = 'Address-index rows only. No full journal date counts supplied.'
    return report


def visual(report, sites):
    esc = lambda value: html.escape(str(value))
    rows = ''.join('<tr><td>' + '</td><td>'.join(map(esc, (r['asset'], r['role'], r['classification'],
                f"{r['rows']:,}", ', '.join(sorted({d['source'] for d in r['readings']}))))) + '</td></tr>'
                for r in sorted(report['matches'], key=lambda r: -r['rows']))
    def table(title, entries):
        return '<h2>' + esc(title) + '</h2><table><thead><tr><th>Source and category</th><th>Journal rows</th></tr></thead>' + ''.join(
            f'<tr><td>{esc(name)}</td><td>{count:,}</td></tr>' for name,count in entries) + '</table>'
    summary = ''.join(f'<p><strong>{esc(name)}</strong> · {len(ids)} exact radio identities in attributed surveys</p>'
                      for name,ids in sites.items())
    return ('''<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>DD Pocket · private identification evidence</title><style>
body{font:1.05rem/1.5 system-ui,sans-serif;color:#e8f0ef;background:#111c21;max-width:58rem;margin:2rem auto;padding:0 1rem}
h1,h2{line-height:1.2}h2{margin-top:2rem}th,td{padding:.45rem .65rem;text-align:left;border-bottom:1px solid #415059}th{color:#7ef0c5}
table{border-collapse:collapse;max-width:100%;display:block;overflow:auto}strong{color:#9cdeff}td:nth-child(4){font-variant-numeric:tabular-nums}
</style><main><h1>Equipment identification evidence</h1>''' +
        f"<p><strong>{report['journal_rows']:,} historical journal rows</strong> · {report['exact_rows_by_assignment'].get('verified',0):,} "
        "matched a verified, undisputed equipment identity with the same radio role.</p>" +
        '<h2>Exact matches</h2><table><thead><tr><th>Equipment</th><th>Identity role</th><th>Assignment</th><th>Rows</th><th>Receiver source</th></tr></thead>' +
        rows + '</table><p>Counts include each listed source category. Explore historical-matches.json for timestamps and measured RSSI. '
        'Cached observations, dwell summaries and local events have separate categories. Readings describe the receiver at the time of collection.</p>' +
        table('Receiver coverage', ((s+' · '+cat,n) for s,cats in sorted(report['by_source_category'].items()) for cat,n in sorted(cats.items()))) +
        '<h2>Site history</h2>' + summary + '<p>Recurrence describes a site. Verifying ownership requires independent evidence for that specific identity.</p></main></html>').encode()


def publish(files, destination):
    if destination.exists():
        raise FileExistsError(f"Preserved existing package at {destination}")
    sums = ''.join(f'{digest(files[name])}  {name}\n' for name in sorted(files)).encode()
    with tempfile.NamedTemporaryFile(dir=destination.parent, prefix='.dd-pocket-', suffix='.zip') as temp:
        with zipfile.ZipFile(temp, 'w', compression=zipfile.ZIP_DEFLATED) as archive:
            for name, data in sorted({**files, 'SHA256SUMS': sums}.items()):
                archive.writestr(name, data)
        temp.flush()
        os.fsync(temp.fileno())
        with zipfile.ZipFile(temp.name) as archive:
            if archive.testzip() or sorted(archive.namelist()) != sorted([*files, 'SHA256SUMS']) or archive.read('SHA256SUMS') != sums:
                raise ValueError("ZIP validation failed")
            for name in files:
                if digest(archive.read(name)) != digest(files[name]):
                    raise ValueError(f"ZIP member integrity failed: {name}")
        os.link(temp.name, destination)
    return digest(destination.read_bytes())


def assemble(run, offered_run, reports):
    plain = ('assets.json','bluetooth-controllers.json','paired-peripherals.json','usb-receivers.json',
             'identity-candidates.json','conflicts.json','changes.json','site-visits.json','source-status.json',
             'collection-report.md','engineering-ledger.md')
    source = checked_members(run, (*plain,'network-interfaces.json','hosts.json','journal-index.json','registry-preview.json'))
    files = {name: source[name] for name in plain}
    offered = checked_members(offered_run, ['registry-preview.json'])['registry-preview.json']
    assets = json.loads(source['assets.json'])
    allowed_ids = {a['id'] for a in assets}
    for preview in [offered, source['registry-preview.json']]:
        doc = json.loads(preview)
        if doc.get('schema') != 'dd-pocket-asset-inventory-v1' or any(a['id'] not in allowed_ids for a in doc['assets']):
            raise ValueError("Review file contains an asset outside the current private analysis scope")
    interfaces = [select(r, 'host asset_id name medium current permanent assignment state ipv4 ssid bssid collected_at lan_records')
                  for r in json.loads(source['network-interfaces.json']) if r.get('medium') in ('ethernet','wifi')]
    files['network-interfaces.json'] = encoded(interfaces)
    hosts = {}
    for name,h in json.loads(source['hosts.json']).items():
        hosts[name] = select(h, 'schema hostname configured_name os model manufacturer collected_at limitations')
        hosts[name]['tailscale'] = select(h.get('tailscale',{}),'HostName ID TailscaleIPs Online')
        hosts[name]['physical_interfaces'] = [r['name'] for r in interfaces if r['host']==name]
    files['hosts.json'] = encoded(hosts)
    report = evidence(assets, json.loads(source['journal-index.json']), json.loads(source['conflicts.json']),
                      json.loads(source['registry-preview.json']).get('dates'))
    files['historical-matches.json'] = encoded(report)
    files['overview.html'] = visual(report, json.loads(source['site-visits.json']))
    files['registry-preview.json'] = offered
    files['current-registry-preview.json'] = source['registry-preview.json']
    files['analysis-manifest.json'] = encoded(dict(schema='dd-pocket-private-inventory-analysis-v1', session=run.name,
             offered_run=offered_run.name, current_preview_sha256=digest(source['registry-preview.json']),
             offered_preview_sha256=digest(offered), journal_rows=report['journal_rows'],
             coverage='Selected authenticated sources and attributed surveys. Neighbors, virtual interfaces, raw captures and GPS tracks omitted.'))
    for name in ('README.md','physical-acceptance.md','engineering-validation.md','receiver-assessment.md'):
        files[name] = (reports / name).read_bytes()
    return files


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ('run','offered-run','reports','output'):
        parser.add_argument('--'+flag, required=True, type=Path)
    args = parser.parse_args()
    print(publish(assemble(args.run, args.offered_run, args.reports), args.output))
