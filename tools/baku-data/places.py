#!/usr/bin/env python3
"""Offline place list for Baku (bridge res/raw/baku_places.bin).

Usage: places.py azerbaijan-latest.osm.pbf out.bin
Named airports, stations, hotels, sights, malls, parks, hospitals and the like inside the
Baku box, from OpenStreetMap (ODbL). One gzip text line per place:
lat <TAB> lon <TAB> rank <TAB> shown name <TAB> search text (folded names + aliases).
"""
import gzip, sys
import osmium

S, W, N, E = 40.0, 49.4, 40.65, 50.45
RANK = {'aeroway=aerodrome': 1, 'aeroway=terminal': 1, 'railway=station': 2, 'public_transport=station': 3,
        'amenity=bus_station': 3, 'tourism=hotel': 4, 'tourism=hostel': 4, 'tourism=guest_house': 4,
        'tourism=attraction': 4, 'tourism=museum': 4, 'tourism=viewpoint': 4, 'shop=mall': 4,
        'historic=monument': 4, 'historic=castle': 4, 'tourism=theme_park': 4, 'amenity=theatre': 5,
        'leisure=park': 5, 'amenity=university': 5, 'office=diplomatic': 5, 'amenity=embassy': 5,
        'leisure=stadium': 5, 'amenity=place_of_worship': 5, 'building=mosque': 5, 'amenity=marketplace': 5,
        'leisure=water_park': 5, 'amenity=cinema': 5, 'amenity=arts_centre': 5, 'amenity=hospital': 6}
# words people say that OSM names don't hold
ALIAS = {'aeroway=aerodrome': 'аэропорт airport aeroport', 'aeroway=terminal': 'аэропорт терминал airport terminal',
         'railway=station': 'станция railway station', 'public_transport=station': 'станция station',
         'amenity=bus_station': 'автовокзал автостанция bus station', 'tourism=hotel': 'гостиница отель hotel',
         'tourism=hostel': 'хостел hostel', 'shop=mall': 'торговый центр тц молл mall',
         'amenity=hospital': 'больница hospital', 'leisure=park': 'парк park', 'tourism=museum': 'музей museum'}
NAMES = ('name', 'name:ru', 'name:en', 'name:az', 'alt_name', 'old_name', 'official_name', 'int_name', 'iata', 'short_name')


def fold(s):
    s = s.lower().replace('ё', 'е').replace('\u0307', '')
    a = s.translate(str.maketrans('əışçğöü', 'aiscgou'))
    b = s.translate(str.maketrans('əışçğöü', 'eiscgou'))
    out = a if a == b else a + ' ' + b
    return ' '.join(out.replace('\t', ' ').split())


rows = {}


class H(osmium.SimpleHandler):
    def add(self, tags, lat, lon):
        if not (S < lat < N and W < lon < E):
            return
        kinds = [k for k in RANK if tags.get(k.split('=')[0]) == k.split('=')[1]]
        if not kinds:
            return
        kind = min(kinds, key=lambda k: RANK[k])
        names = [tags.get(k) for k in NAMES if tags.get(k)]
        if not names:
            return
        shown = tags.get('name:ru') or tags.get('name') or names[0]
        text = fold(' | '.join(names)) + ' | ' + ALIAS.get(kind, '')
        if tags.get('railway') == 'station' and 'baku' in text and ('central' in text or 'пассажир' in text):
            text += ' центральный вокзал жд железнодорожный'
            shown = 'Железнодорожный вокзал Баку'
        rank = RANK[kind]
        if kind == 'aeroway=aerodrome' and ('international' in text or 'beynalxalq' in text):
            rank = 0  # GYD before the small airfields
        if 'центральный вокзал' in text:
            rank = 0
        key = (shown, round(lat, 3), round(lon, 3))
        rows[key] = '%.5f\t%.5f\t%d\t%s\t%s' % (lat, lon, RANK[kind], shown.replace('\t', ' '), text.strip())
        rows[key] = rows[key].replace('\t%d\t' % RANK[kind], '\t%d\t' % rank, 1)

    def node(self, n):
        if n.location.valid():
            self.add(n.tags, n.location.lat, n.location.lon)

    def way(self, w):
        pts = [(x.lat, x.lon) for x in w.nodes if x.location.valid()]
        if pts:
            self.add(w.tags, sum(p[0] for p in pts) / len(pts), sum(p[1] for p in pts) / len(pts))


H().apply_file(sys.argv[1], locations=True)
with gzip.open(sys.argv[2], 'wt', encoding='utf-8') as f:
    for r in sorted(rows.values(), key=lambda r: int(r.split('\t')[2])):
        f.write(r + '\n')
print(len(rows), 'places')
