# Preview end-to-end test

Runs the real bridge code (BakuMap install, MapFetcher tiles, BakuRoads, TransitData, planner,
OsmAnd GPX parser, BridgeService.mapMessages/routeMessage/lineStages/transitLine) and the real
glasses code (MapStore, NavView) over the actual text lines of the link, with two threads
sending at once, and draws every preview stage from what the glasses received.

1. Compile the bridge against android-all (classes in /tmp/e2e/cls, R from aapt).
2. Compile shim + shimstub + navglasses (without its activities and Bluetooth/voice classes) +
   navshared + src against /tmp/e2e/cls.
3. `java -cp all:cls:android-all.jar kz.rokid.nav.E2E navphone/src/main/res/raw <out> routes2.json`

The shim draws android.graphics with Java2D. No network: routing/Overpass fall back as offline.
