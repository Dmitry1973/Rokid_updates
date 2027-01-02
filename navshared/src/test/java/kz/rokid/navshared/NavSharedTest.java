package kz.rokid.navshared;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

public class NavSharedTest {

    @Test
    public void messageRoundTripWithEscapes() {
        NavMessage m = new NavMessage(NavMessage.TYPE_NAV)
                .put(NavKeys.STREET, "ул. Абая\tд=5\\x\nновая")
                .put(NavKeys.DIST, 120)
                .put(NavKeys.ACTIVE, true);
        String line = m.encode();
        assertFalse(line.contains("\n"));
        NavMessage back = NavMessage.decode(line);
        assertEquals("nav", back.type());
        assertEquals("ул. Абая\tд=5\\x\nновая", back.get(NavKeys.STREET));
        assertEquals(120, back.getInt(NavKeys.DIST, -1));
        assertTrue(back.getBool(NavKeys.ACTIVE));
        assertEquals(-1, back.getInt("missing", -1));
    }

    @Test
    public void decodeRejectsGarbage() {
        assertNull(NavMessage.decode(""));
        assertNull(NavMessage.decode("no type here"));
        assertEquals("go", NavMessage.decode("t=go\tq=Абая 10\r").type());
    }

    @Test
    public void distanceRounding() {
        assertEquals("120\u00a0м", Fmt.distance(123));
        assertEquals("0\u00a0м", Fmt.distance(4));
        assertEquals("350\u00a0м", Fmt.distance(361));
        assertEquals("1\u00a0км", Fmt.distance(990));
        assertEquals("1,2\u00a0км", Fmt.distance(1234));
        assertEquals("3\u00a0км", Fmt.distance(2990));
        assertEquals("12\u00a0км", Fmt.distance(12400));
        assertEquals("—", Fmt.distance(-1));
    }

    @Test
    public void durationFormat() {
        assertEquals("1\u00a0мин", Fmt.duration(10));
        assertEquals("14\u00a0мин", Fmt.duration(14 * 60));
        assertEquals("1\u00a0ч 05\u00a0мин", Fmt.duration(65 * 60));
    }

    @Test
    public void maneuverText() {
        assertEquals("направо", Maneuver.text(Maneuver.TR, 0));
        assertEquals("круг, 2-й съезд", Maneuver.text(Maneuver.RNDB, 2));
        assertEquals(Maneuver.Arrow.UTURN_RIGHT, Maneuver.arrow(Maneuver.TRU));
        assertEquals(Maneuver.Arrow.STRAIGHT, Maneuver.arrow(0));
    }

    @Test
    public void guidanceWithNewOsmAndFields() {
        Guidance g = new Guidance();
        g.setOsmAndState("ok");
        g.onDirection(1000, 350, Maneuver.TR, false, 0, "пр. Назарбаева", 8400, 1200);
        g.onSpeed(1000, 17.8f);
        NavMessage m = g.toMessage(2000, 17 * 60 + 5);
        assertTrue(m.getBool(NavKeys.ACTIVE));
        assertEquals(350, m.getInt(NavKeys.DIST, -1));
        assertEquals("пр. Назарбаева", m.get(NavKeys.STREET));
        assertEquals(8400, m.getInt(NavKeys.LEFT_DIST, -1));
        assertEquals("17:25", m.get(NavKeys.ETA));
        assertEquals(64, m.getInt(NavKeys.SPEED, -1));
    }

    @Test
    public void guidanceFallsBackToRouteCalcTime() {
        Guidance g = new Guidance();
        g.onVoice(0, Arrays.asList("route_new_calc", "5230.0", "900.0"),
                Collections.singletonList("Маршрут рассчитан, <break/>5 километров"));
        g.onDirection(60000, 200, Maneuver.TL, false, 0, null, null, null);
        NavMessage m = g.toMessage(60000, 23 * 60 + 50);
        assertEquals(840, m.getInt(NavKeys.LEFT_TIME, -1));
        assertEquals("00:04", m.get(NavKeys.ETA));
        assertFalse(m.has(NavKeys.LEFT_DIST));
        assertEquals("Маршрут рассчитан, 5 километров", m.get(NavKeys.SAY));
    }

    @Test
    public void guidanceTimesOutAndArrives() {
        Guidance g = new Guidance();
        g.onDirection(0, 50, Maneuver.C, false, 0, "", 50, 30);
        assertTrue(g.isActive(5000));
        g.onVoice(6000, Collections.singletonList("reached_destination"), null);
        NavMessage m = g.toMessage(7000, 0);
        assertTrue(m.getBool(NavKeys.ARRIVED));
        assertFalse(m.getBool(NavKeys.ACTIVE));
        assertFalse(g.isActive(20000));
        assertFalse(g.toMessage(20000, 0).has(NavKeys.DIST));
    }

    @Test
    public void parsesOsmAndTurnXml() {
        assertEquals(Maneuver.TR, Maneuver.parseXml("TR")[0]);
        assertEquals(Maneuver.TSHL, Maneuver.parseXml("TSHL")[0]);
        int[] r = Maneuver.parseXml("RNDB3");
        assertEquals(Maneuver.RNDB, r[0]);
        assertEquals(3, r[1]);
        assertEquals(Maneuver.C, Maneuver.parseXml(null)[0]);
        assertEquals(Maneuver.C, Maneuver.parseXml("EXIT5")[0]);
    }

    @Test
    public void appInfoKeepsGuidanceAliveWithoutCallbacks() {
        Guidance g = new Guidance();
        g.setOsmAndState("ok");
        g.onAppInfo(1000, 240, Maneuver.TL, 0, "ул. Абая", 1200, 840, Maneuver.TR, 300);
        assertTrue(g.hasFreshAppInfo(2000));
        NavMessage m = g.toMessage(2000, 12 * 60);
        assertTrue(m.getBool(NavKeys.ACTIVE));
        assertEquals(240, m.getInt(NavKeys.DIST, -1));
        assertEquals("ул. Абая", m.get(NavKeys.STREET));
        assertEquals(Maneuver.TR, m.getInt(NavKeys.NEXT_TURN, -1));
        assertEquals(300, m.getInt(NavKeys.NEXT_DIST, -1));
        assertEquals("12:14", m.get(NavKeys.ETA));
    }

    @Test
    public void mapFeatureRoundTripAndSimplify() {
        MapFeature f = new MapFeature(MapFeature.BUILDING, "12А", 15, new int[] {0, 0, 40, 0, 40, -70, 0, -70});
        MapFeature back = MapFeature.fromMessage(NavMessage.decode(f.toMessage().encode()));
        assertEquals(MapFeature.BUILDING, back.kind);
        assertEquals("12А", back.label);
        assertEquals(15, back.height);
        assertEquals(8, back.xy.length);
        assertEquals(-70, back.xy[5]);
        int[] s = MapFeature.simplify(new double[] {0, 0, 10, 0.3, 20, -0.2, 30, 0, 30, 40}, 1.0);
        assertEquals(6, s.length); // the near-straight middle points are dropped
    }

    @Test
    public void geoLocalMeters() {
        double e = Geo.east(43.25, 76.97, 76.97 + 0.001);
        assertTrue(e > 79 && e < 82);
        assertEquals(111.32, Geo.north(43.25, 43.251), 0.01);
        assertEquals(43250000, Geo.e6(43.25));
    }

    @Test
    public void voiceModeWords() {
        assertEquals(NavKeys.PROFILE_WALK, VoiceWords.parseMode("Пешком"));
        assertEquals(NavKeys.PROFILE_CAR, VoiceWords.parseMode("на машине"));
        assertEquals(NavKeys.PROFILE_CAR, VoiceWords.parseMode("Авто."));
        assertEquals(NavKeys.PROFILE_TRANSIT, VoiceWords.parseMode("на автобусе"));
        assertEquals(NavKeys.PROFILE_TRANSIT, VoiceWords.parseMode("общественным транспортом"));
        assertEquals(null, VoiceWords.parseMode("не знаю"));
    }

    @Test
    public void voiceChoiceWords() {
        assertEquals(0, VoiceWords.parseChoice("да", 3));
        assertEquals(1, VoiceWords.parseChoice("второй", 3));
        assertEquals(VoiceWords.UNKNOWN, VoiceWords.parseChoice("третий", 2));
        assertEquals(VoiceWords.CANCEL, VoiceWords.parseChoice("нет, отмена", 3));
        assertEquals(VoiceWords.UNKNOWN, VoiceWords.parseChoice("дальше", 3));
    }

    @Test
    public void headingHoldsCourseThenFollowsHead() {
        HeadingFusion f = new HeadingFusion();
        assertEquals(-1, f.heading(HeadingFusion.MODE_HEAD, 0));
        f.onCourse(90, 0, 0); // standing: course held, no alignment
        assertEquals(90, f.heading(HeadingFusion.MODE_HEAD, 0));
        assertEquals(HeadingFusion.SRC_COURSE, f.source());
        // walking east while the gyro says 10 deg: offset 80 (after proven walking: steps, 20 m)
        for (int t = 0; t <= 16000; t += 100) {
            f.onHead(10, t);
            walkShake(f, t);
            if (t % 1000 == 0) f.onCourse(90, 5, 8, t);
        }
        f.onHead(10, 4000 + 2000); // keep the yaw fresh
        assertEquals(90, f.heading(HeadingFusion.MODE_HEAD, 4000));
        assertEquals(HeadingFusion.SRC_HEAD, f.source());
        // standing, head turned 30 deg right
        f.onHead(40, 4100);
        assertEquals(120, f.heading(HeadingFusion.MODE_HEAD, 4100));
        assertEquals(90, f.heading(HeadingFusion.MODE_COURSE, 4100));
        assertEquals(-1, f.heading(HeadingFusion.MODE_NORTH, 4100));
        // wrap around north
        f.onHead(-100, 4200);
        assertEquals(340, f.heading(HeadingFusion.MODE_HEAD, 4200));
    }

    @Test
    public void standingStillNeverAlignsByGpsAndABadCompassHeals() {
        // 01-02 on the table: compass first said 89 (not settled), then about 316; a stale GPS
        // course 209 with noisy speed and poor accuracy came for 100 s
        HeadingFusion f = new HeadingFusion();
        int t = 0;
        for (; t <= 1000; t += 100) {
            f.onHead(-90, t);
            if (t % 500 == 0) f.onPhoneCompass(89, t); // swinging: only 1 s
        }
        for (; t <= 2500; t += 100) {
            f.onHead(-90, t);
            if (t % 500 == 0) f.onPhoneCompass(239 + (t / 500) * 20, t); // 259, 279…: not settled
        }
        assertFalse(f.aligned());
        for (; t <= 7000; t += 100) {
            f.onHead(-90, t);
            if (t % 500 == 0) f.onPhoneCompass(316, t);
        }
        assertEquals(316, f.heading(HeadingFusion.MODE_HEAD, t - 100));
        for (; t <= 110000; t += 100) {
            f.onHead(-90, t);
            if (t % 1000 == 0) f.onCourse(209, 4, 40, t); // stale course, indoor accuracy
        }
        assertEquals(316, f.heading(HeadingFusion.MODE_HEAD, t - 100));
        // a course jumping around at walking speed proves nothing either
        int[] jump = {16, 1, 46, 8, 20, 25, 190, 200};
        for (int i = 0; i < 40; i++) {
            f.onHead(-90, t);
            f.onCourse(jump[i % jump.length], 4, 10, t);
            t += 1000;
        }
        f.onHead(-90, t);
        assertEquals(316, f.heading(HeadingFusion.MODE_HEAD, t));
        // no automatic re-align: the phone picked up and held elsewhere (glasses still) keeps the map;
        // only the menu request takes the new reading
        HeadingFusion g = new HeadingFusion();
        int u = 0;
        for (; u <= 4000; u += 100) {
            g.onHead(-90, u);
            if (u % 500 == 0) g.onPhoneCompass(89, u);
        }
        assertEquals(89, g.heading(HeadingFusion.MODE_HEAD, 4000));
        for (; u <= 12000; u += 100) {
            g.onHead(-90, u);
            if (u % 500 == 0) g.onPhoneCompass(316, u);
        }
        assertEquals(89, g.heading(HeadingFusion.MODE_HEAD, 12000));
        g.requestCompass();
        for (; u <= 16000; u += 100) {
            g.onHead(-90, u);
            if (u % 500 == 0) g.onPhoneCompass(316, u);
        }
        assertEquals(316, g.heading(HeadingFusion.MODE_HEAD, 16000));
    }

    @Test
    public void spokenAddresses() {
        assertEquals("7 микрорайон дом 20", AddressWords.normalize("седьмой микрорайон, дом двадцать"));
        assertEquals("25 микрорайон 3", AddressWords.normalize("двадцать пятый мкр 3"));
        assertEquals("проспект абая 10", AddressWords.normalize("Проспект Абая десять"));
        String[] md = AddressWords.microdistrict(AddressWords.normalize("седьмой микрорайон, дом двадцать"));
        assertEquals("7", md[0]);
        assertEquals("20", md[1]);
        md = AddressWords.microdistrict(AddressWords.normalize("7-й микрорайон, 20"));
        assertEquals("7", md[0]);
        assertEquals("20", md[1]);
        md = AddressWords.microdistrict("7-20");
        assertEquals("20", md[1]);
        assertEquals(null, AddressWords.microdistrict("проспект абая 10"));
    }

    @Test
    public void ownPromptIsNoAnswer() {
        assertEquals(null, VoiceWords.parseMode("пешком на машине или на транспорте"));
        assertTrue(VoiceWords.isEcho("пешком на машине или на транспорте", "Пешком, на машине, или на транспорте?"));
        assertTrue(!VoiceWords.isEcho("на машине", "Пешком, на машине, или на транспорте?"));
        assertEquals(VoiceWords.UNKNOWN, VoiceWords.parseChoice("точно туда", 1));
    }

    @Test
    public void phoneCompassAlignsHeadWhileStanding() {
        HeadingFusion f = new HeadingFusion();
        for (int t = 0; t <= 4000; t += 100) {
            f.onHead(10, t);
            if (t % 500 == 0) f.onPhoneCompass(200, t); // standing, phone in hand points 200, settled
        }
        assertEquals(200, f.heading(HeadingFusion.MODE_HEAD, 4000));
        f.onHead(40, 4100); // head turns right 30
        assertEquals(230, f.heading(HeadingFusion.MODE_HEAD, 4100));
        // walking: GPS course wins (after proven walking) and the compass may not override it
        for (int t = 4200; t <= 22000; t += 100) {
            f.onHead(40, t);
            walkShake(f, t);
            if (t % 1000 == 0) f.onCourse(100, 5, 6, t);
        }
        assertEquals(100, f.heading(HeadingFusion.MODE_HEAD, 22000));
        for (int t = 22100; t <= 30000; t += 100) {
            f.onHead(40, t);
            if (t % 500 == 0) f.onPhoneCompass(300, t);
        }
        assertEquals(100, f.heading(HeadingFusion.MODE_HEAD, 30000));
    }

    @Test
    public void compassAlignsOnceAndTouchHoldsHeading() {
        HeadingFusion f = new HeadingFusion();
        for (int t = 0; t <= 4000; t += 100) {
            f.onHead(10, t);
            if (t % 500 == 0) f.onPhoneCompass(200, t);
        }
        assertEquals(200, f.heading(HeadingFusion.MODE_HEAD, 4000));
        // head turns, phone stays: the compass must not pull the map back
        for (int t = 4100; t <= 6000; t += 100) {
            f.onHead(70, t);
            if (t % 500 == 0) f.onPhoneCompass(200, t);
        }
        assertEquals(260, f.heading(HeadingFusion.MODE_HEAD, 6000));
        // a temple swipe nudges the glasses by 8 deg: map holds, then the nudge stays out
        f.hold(6100);
        f.onHead(78, 6200);
        assertEquals(260, f.heading(HeadingFusion.MODE_HEAD, 6300));
        assertEquals(268, f.heading(HeadingFusion.MODE_HEAD, 7200)); // resumes, nothing absorbed
    }

    @Test
    public void headPitchMovesCameraWithDeadZone() {
        PitchCamera p = new PitchCamera();
        long t = 0;
        p.onPitch(-10, t);
        for (int i = 0; i < 50; i++) p.onPitch(-10 + (i % 2 == 0 ? 2 : -2), t += 20); // walking bob
        assertEquals(45, Math.round(p.tilt(45)));
        for (int i = 0; i < 50; i++) p.onPitch(5, t += 20); // look up 15 deg
        assertTrue(p.tilt(45) < 35);
        for (int i = 0; i < 50; i++) p.onPitch(-30, t += 20); // look down 20 deg
        assertTrue(p.tilt(45) > 60);
    }

    @Test
    public void firstTurnOfRouteLine() {
        // north 100 m (in 4 points), then west 100 m: a left turn after ~100 m
        double lat0 = 43.25, lon0 = 76.95;
        double dLat = 100 / 111195.0;
        double dLon = 100 / (111195.0 * Math.cos(Math.toRadians(lat0)));
        double[] r = {lat0, lon0, lat0 + dLat / 3, lon0, lat0 + 2 * dLat / 3, lon0, lat0 + dLat, lon0,
                lat0 + dLat, lon0 - dLon};
        double[] t = RouteShape.firstTurn(r, lat0, lon0, 35);
        assertEquals(100, Math.round(t[0] / 10) * 10);
        assertEquals(-1, (int) t[1]);
        // south first, then east: right turn
        double[] r2 = {lat0, lon0, lat0 - dLat, lon0, lat0 - dLat, lon0 - dLon};
        assertEquals(1, (int) RouteShape.firstTurn(r2, lat0, lon0, 35)[1]);
    }

    @Test
    public void turnMatchSkipsTheLegOntoTheLine() {
        // line starts 60 m east of the user and goes north 200 m, then turns right
        double lat0 = 43.25, lon0 = 76.95;
        double m = 1 / 111195.0;
        double e = 1 / (111195.0 * Math.cos(Math.toRadians(lat0)));
        double[] r = {lat0, lon0 + 60 * e, lat0 + 100 * m, lon0 + 60 * e, lat0 + 200 * m, lon0 + 60 * e,
                lat0 + 200 * m, lon0 + 160 * e};
        // OsmAnd: left onto the street at 60 m (leg from the yard), then right after 260 m
        assertTrue(RouteShape.turnMatches(r, lat0, lon0, 60, -1, 260, 1));
        // the line goes another way at its first turn: no match
        assertFalse(RouteShape.turnMatches(r, lat0, lon0, 60, -1, 260, -1));
        // standing on the line: the next turn itself is compared
        assertTrue(RouteShape.turnMatches(r, lat0 + 100 * m, lon0 + 60 * e, 100, 1, -1, 0));
    }

    @Test
    public void bicycleMode() {
        assertEquals(NavKeys.PROFILE_BIKE, VoiceWords.parseMode("на велосипеде"));
        assertEquals(NavKeys.PROFILE_BIKE, VoiceWords.parseMode("еду на велике"));
        assertEquals(NavKeys.PROFILE_CAR, VoiceWords.parseMode("поеду на машине"));
        assertNull(VoiceWords.parseMode("пешком, на велосипеде, на машине, или на транспорте"));
        assertEquals("bike", NavKeys.lineProfile("bicycle"));
        assertEquals("car", NavKeys.lineProfile("motorcycle"));
        assertEquals("foot", NavKeys.lineProfile("pedestrian"));
        assertNull(NavKeys.lineProfile("public_transport"));
    }

    /** Line from (east, north) points in meters around a fixed origin. */
    private static double[] lineM(double... en) {
        double lat0 = 43.25, lon0 = 76.95;
        double[] r = new double[en.length];
        for (int i = 0; i + 1 < en.length; i += 2) {
            r[i] = lat0 + en[i + 1] / 111195.0;
            r[i + 1] = lon0 + en[i] / (111195.0 * Math.cos(Math.toRadians(lat0)));
        }
        return r;
    }

    private static double latM(double n) {
        return 43.25 + n / 111195.0;
    }

    private static double lonM(double e) {
        return 76.95 + e / (111195.0 * Math.cos(Math.toRadians(43.25)));
    }

    @Test
    public void deviceCasesOfTheNight() {
        // Right line (00:25:30 / 00:26:20): user ~20 m off, line's first turn left at ~61 m;
        // OsmAnd left at 57..59 m (sometimes counted as the leg) then left at 167 m.
        double[] right = lineM(20, 0, 20, 40, 20, 41, -200, 41, -200, 300);
        for (int noise = -6; noise <= 6; noise += 2) {
            double uLat = latM(0), uLon = lonM(noise); // 14..26 m from the line
            assertTrue("noise " + noise, RouteShape.turnMatches(right, uLat, uLon, 57, -1, 167, -1));
            assertTrue("noise " + noise, RouteShape.turnMatches(right, uLat, uLon, 59, -1, -1, 0));
            assertTrue("noise " + noise, RouteShape.turnMatches(right, uLat, uLon, 62, -1, 230, 1));
        }
        // Wrong line from the start (23:4x): OsmAnd left at 124..127 m, the line goes the other
        // way round the block, first turn right at ~228 m.
        double[] wrong = lineM(20, 0, 20, -200, 20, -201, 300, -201, 300, 300);
        for (int noise = -6; noise <= 6; noise += 2) {
            double uLat = latM(0), uLon = lonM(noise);
            assertFalse("noise " + noise, RouteShape.turnMatches(wrong, uLat, uLon, 124, -1, 290, -1));
            assertFalse("noise " + noise, RouteShape.turnMatches(wrong, uLat, uLon, 127, -1, -1, 0));
        }
        // Alternative 1 of the Holiday Inn route (first turn left at 276 m) vs OsmAnd left at 124:
        double[] alt1 = lineM(20, 0, 20, 255, 20, 256, -300, 256);
        assertFalse(RouteShape.turnMatches(alt1, latM(0), lonM(0), 124, -1, 400, 1));
        // Shared route from the yard: OsmAnd right at 57 m (leg), line's first turn right at 238 m
        double[] shared = lineM(60, 0, 60, 218, 60, 219, 300, 219);
        assertTrue(RouteShape.turnMatches(shared, latM(0), lonM(0), 57, 1, 240, 1));
    }

    // ---- OffRouteRule: the 30 s renewal loop while standing still off the road -----------------

    private static final double M_LAT = 1 / 111320.0;

    @Test
    public void standingFiftyMetresFromTheRoadNeverRenews() {
        OffRouteRule rule = new OffRouteRule();
        java.util.Random rnd = new java.util.Random(7);
        double lat0 = 43.25, lon0 = 76.95;
        Object line = new Object();
        int renewals = 0;
        for (int t = 0; t < 1800; t++) { // 30 min, one fix a second
            double nLat = (rnd.nextGaussian() * 8) * M_LAT;
            double off = 48 + rnd.nextGaussian() * 6; // 42..55 m, as in the log
            if (rule.check(line, t * 1000L, lat0 + nLat, lon0, off)) {
                renewals++;
                line = new Object(); // the new line again starts on the same road
            }
        }
        assertEquals(0, renewals);
    }

    @Test
    public void walkingAwayFromTheLineRenewsOnceThenWaits() {
        OffRouteRule rule = new OffRouteRule();
        java.util.Random rnd = new java.util.Random(3);
        double lat0 = 43.25, lon0 = 76.95;
        Object line = new Object();
        long firstAt = -1;
        int renewals = 0;
        for (int t = 0; t < 120; t++) { // walks straight away from the line at 1.3 m/s
            double away = 1.3 * t;
            double off = away + rnd.nextGaussian() * 4;
            if (rule.check(line, t * 1000L, lat0 + (away + rnd.nextGaussian() * 4) * M_LAT, lon0, Math.max(0, off))) {
                renewals++;
                if (firstAt < 0) firstAt = t;
                line = new Object();
                break;
            }
        }
        assertEquals(1, renewals);
        assertTrue("renewed at " + firstAt + " s", firstAt >= 30 && firstAt <= 60);
        // the new line starts ~156 m away on the nearest road; he stops there: no more renewals
        double here = lat0 + 156 * M_LAT;
        for (int t = 120; t < 1200; t++) {
            assertFalse(rule.check(line, t * 1000L, here + rnd.nextGaussian() * 8 * M_LAT, lon0,
                    60 + rnd.nextGaussian() * 6));
        }
    }

    @Test
    public void walkingOnAwayFromRenewedLinesSpacesRenewalsOut() {
        OffRouteRule rule = new OffRouteRule();
        double lat0 = 43.25, lon0 = 76.95;
        Object line = new Object();
        java.util.List<Integer> at = new java.util.ArrayList<Integer>();
        double baseAway = 0;
        for (int t = 0; t < 900; t++) { // keeps walking off every new line (wrong road on the map)
            double away = 1.3 * t;
            if (rule.check(line, t * 1000L, lat0 + away * M_LAT, lon0, away - baseAway)) {
                at.add(t);
                line = new Object();
                baseAway = away - 20; // the new line starts 20 m from him
            }
        }
        assertTrue(at.toString(), at.size() >= 3);
        for (int k = 1; k < at.size(); k++) {
            assertTrue(at.toString(), at.get(k) - at.get(k - 1) >= (k == 1 ? 30 : 60));
        }
    }

    @Test
    public void reachingTheLineThenLeavingItRenewsAtFortyMetres() {
        OffRouteRule rule = new OffRouteRule();
        java.util.Random rnd = new java.util.Random(11);
        double lat0 = 43.25, lon0 = 76.95;
        Object line = new Object();
        int t = 0;
        // starts 48 m off (yard), walks 40 s to the line
        for (; t < 40; t++) {
            double off = Math.max(0, 48 - 1.3 * t + rnd.nextGaussian() * 3);
            assertFalse(rule.check(line, t * 1000L, lat0 + 1.3 * t * M_LAT, lon0, off));
        }
        // follows the line 60 s, then turns off it and walks away
        for (; t < 100; t++) {
            assertFalse(rule.check(line, t * 1000L, lat0 + 52 * M_LAT, lon0 + 1.3 * (t - 40) * M_LAT * 1.4,
                    Math.abs(rnd.nextGaussian() * 4)));
        }
        int renewedAt = -1;
        for (; t < 200; t++) {
            double away = 1.3 * (t - 100);
            if (rule.check(line, t * 1000L, lat0 + (52 + away) * M_LAT, lon0 + 78 * M_LAT * 1.4,
                    away + rnd.nextGaussian() * 3)) {
                renewedAt = t - 100;
                break;
            }
        }
        // 40 m off after ~31 s, plus the 10 s hold; never needs ~88 m (~68 s + hold)
        assertTrue("renewed " + renewedAt + " s after leaving", renewedAt >= 30 && renewedAt <= 50);
    }

    // ---- trip from another start ----------------------------------------------------------

    @Test
    public void fromToPhrase() {
        assertArrayEquals(new String[] {"отель хилтон", "площадь фонтанов", ""},
                AddressWords.fromTo("от отеля Хилтон до площади Фонтанов"));
        assertArrayEquals(new String[] {"14 микрорайон дом 38", "9 микрорайон дом 3", ""},
                AddressWords.fromTo("из 14 микрорайона дом 38 до 9 микрорайона дом 3"));
        // Dmitry 12-28: the city first, "из … до …"
        assertArrayEquals(new String[] {"аэропорт", "гостиница ирбис", "баку"},
                AddressWords.fromTo("баку из аэропорта до гостиницы ирбис"));
        assertArrayEquals(new String[] {"аэропорт", "гостиница ирбис", "баку"},
                AddressWords.fromTo("в Баку, из аэропорта до гостиницы Ирбис"));
        assertArrayEquals(new String[] {"аэропорт", "гостиница ирбис", "баку"},
                AddressWords.fromTo("из аэропорта до гостиницы ирбис в городе баку"));
        assertArrayEquals(new String[] {"вокзал", "гостиница ирбис", ""},
                AddressWords.fromTo("до гостиницы ирбис от вокзала"));
        assertArrayEquals(new String[] {"аэропорт", "гостиница ирбис", ""},
                AddressWords.fromTo("с аэропорта в гостиницу ирбис".replace("гостиницу", "гостиницы")));
        assertNull(AddressWords.fromTo("14 микрорайон дом 38"));
        assertNull(AddressWords.fromTo("Холидей Инн"));
    }

    @Test
    public void polylineRunAndProjection() {
        double lat0 = 40.37, lon0 = 49.84; // Baku
        double dLat = 100 / 111320.0;
        double dLon = 100 / (111320.0 * Math.cos(Math.toRadians(lat0)));
        double[] r = {lat0, lon0, lat0 + dLat, lon0, lat0 + dLat, lon0 + dLon}; // 100 m north, 100 m east
        assertEquals(200, Polyline.length(r), 1);
        double[] p = Polyline.pointAt(r, 50);
        assertEquals(lat0 + dLat / 2, p[0], 1e-6);
        assertEquals(0, p[2], 1);
        double[] q = Polyline.pointAt(r, 150);
        assertEquals(lon0 + dLon / 2, q[1], 1e-6);
        assertEquals(90, q[2], 1);
        double[] end = Polyline.pointAt(r, 999);
        assertEquals(lon0 + dLon, end[1], 1e-6);
        assertEquals(150, Polyline.project(r, lat0 + dLat + 10 / 111320.0, lon0 + dLon / 2), 2);
        assertEquals(0, Polyline.project(r, lat0 - dLat, lon0), 1);
    }

    @Test
    public void genitiveNamesGetNominativeForms() {
        assertTrue(AddressWords.nominativeForms("девичьей башни").contains("девичья башня"));
        assertTrue(AddressWords.nominativeForms("приморского бульвара").contains("приморский бульвар"));
        assertTrue(AddressWords.nominativeForms("площади фонтанов").contains("площадь фонтанов"));
        assertTrue(AddressWords.nominativeForms("старого города").contains("старый город"));
        assertTrue(AddressWords.nominativeForms("приморской улицы").contains("приморская улица"));
        assertEquals("девичьей башни", AddressWords.nominativeForms("девичьей башни").get(0));
        assertTrue(AddressWords.nominativeForms("девичьей башни").size() <= 4);
        assertEquals(1, AddressWords.nominativeForms("ибис").size());
    }

    @Test
    public void hereWordsInTheFromStep() {
        assertTrue(VoiceWords.isHere("отсюда"));
        assertTrue(VoiceWords.isHere("Моё местоположение"));
        assertTrue(VoiceWords.isHere("с места"));
        assertTrue(VoiceWords.isHere("от меня"));
        assertFalse(VoiceWords.isHere("аэропорт баку"));
        assertFalse(VoiceWords.isHere("гостиница ибис"));
        assertFalse(VoiceWords.isHere("тутовник"));
    }

    @Test
    public void airportToIbisAsHeSaysIt() {
        // two steps: «Откуда» = "аэропорт баку", «Куда» = "гостиница ирбис" (misheard Ibis)
        assertFalse(VoiceWords.isHere("аэропорт баку"));
        assertNull(AddressWords.fromTo("аэропорт баку"));
        assertNull(AddressWords.fromTo("гостиница ирбис"));
        // one phrase still works
        assertArrayEquals(new String[] {"аэропорт", "гостиница ирбис", "баку"},
                AddressWords.fromTo("баку из аэропорта до гостиницы ирбис"));
        assertTrue(AddressWords.nominativeForms("девичьей башни").contains("девичья башня"));
    }

    @Test
    public void farOsmAndTurnDoesNotMatchANearTurnOfTheLine() {
        // 12-28 log: OsmAnd's next turn 365.7 km away (its route from Aktau), the line turns at 85 m
        double lat0 = 40.47, lon0 = 50.05;
        double m = 1 / 111320.0, mLon = 1 / (111320.0 * Math.cos(Math.toRadians(lat0)));
        double[] turning = {lat0, lon0, lat0 + 85 * m, lon0, lat0 + 85 * m, lon0 + 400 * mLon};
        assertFalse(RouteShape.turnMatches(turning, lat0, lon0, 365700, 1, -1, 0));
        assertFalse(RouteShape.turnMatches(turning, lat0, lon0, 24600, -1, -1, 0));
        // a line straight for 2 km agrees with "no turn for 5 km"
        double[] straight = {lat0, lon0, lat0 + 1000 * m, lon0, lat0 + 2000 * m, lon0};
        assertTrue(RouteShape.turnMatches(straight, lat0, lon0, 5000, 1, -1, 0));
    }

    // ---- public transport (direct trips) ------------------------------------------------

    private static TransitRoute line(String ref, String mode, String to, double lat0, double lon0, double stepNorthM, int n) {
        double[] st = new double[2 * n];
        String[] nm = new String[n];
        for (int i = 0; i < n; i++) {
            st[2 * i] = lat0 + i * stepNorthM / 111320.0;
            st[2 * i + 1] = lon0;
            nm[i] = ref + "-" + i;
        }
        return new TransitRoute(ref, mode, to, -1, st, nm);
    }

    @Test
    public void transitPicksTheDirectionTowardsTheDestination() {
        double lat0 = 40.40, lon0 = 49.85, m = 1 / 111320.0;
        // bus 65 northbound: 20 stops 400 m apart (8 km); its return runs southbound on the other side
        TransitRoute north = line("65", "bus", "Север", lat0, lon0 + 0.0003, 400, 20);
        TransitRoute south = line("65", "bus", "Юг", lat0 + 19 * 400 * m, lon0 - 0.0003, -400, 20);
        java.util.List<TransitRoute> net = java.util.Arrays.asList(south, north);
        java.util.List<TransitPlanner.Option> o = TransitPlanner.plan(net, lat0 + 100 * m, lon0, lat0 + 7000 * m, lon0, 3);
        assertEquals(1, o.size());
        assertEquals("Север", o.get(0).route.to);
        assertEquals(0, o.get(0).from);
        assertTrue(o.get(0).to >= 16 && o.get(0).to <= 18);
        assertTrue(o.get(0).label().startsWith("Автобус 65 → Север"));
        // going back south picks the other direction
        java.util.List<TransitPlanner.Option> back = TransitPlanner.plan(net, lat0 + 7000 * m, lon0, lat0 + 100 * m, lon0, 3);
        assertEquals("Юг", back.get(0).route.to);
    }

    @Test
    public void transitNotOfferedWhenWalkingIsFasterOrNoStopNear() {
        double lat0 = 40.40, lon0 = 49.85, m = 1 / 111320.0;
        TransitRoute north = line("65", "bus", "Север", lat0, lon0, 400, 20);
        java.util.List<TransitRoute> net = java.util.Collections.singletonList(north);
        assertTrue(TransitPlanner.plan(net, lat0, lon0, lat0 + 600 * m, lon0, 3).isEmpty()); // 600 m: walk
        assertTrue(TransitPlanner.plan(net, lat0, lon0 + 0.05, lat0 + 7000 * m, lon0 + 0.05, 3).isEmpty()); // 4 km aside
    }

    @Test
    public void transitMetroBeatsBusAndStopsLeftCountsDown() {
        double lat0 = 40.40, lon0 = 49.85, m = 1 / 111320.0;
        TransitRoute bus = line("65", "bus", "Север", lat0, lon0, 400, 25);
        TransitRoute metro = line("M1", "subway", "Север", lat0, lon0 + 0.002, 1500, 7);
        java.util.List<TransitPlanner.Option> o = TransitPlanner.plan(java.util.Arrays.asList(bus, metro),
                lat0, lon0, lat0 + 9000 * m, lon0, 3);
        assertEquals(2, o.size());
        assertTrue(o.get(0).route.metro());
        TransitPlanner.Option b = o.get(1);
        assertEquals(b.to - b.from, TransitPlanner.stopsLeft(bus, b.from, b.to, bus.lat(b.from), bus.lon(b.from)));
        int mid = (b.from + b.to) / 2;
        assertEquals(b.to - mid, TransitPlanner.stopsLeft(bus, b.from, b.to, bus.lat(mid), bus.lon(mid)));
        assertEquals(1, TransitPlanner.stopsLeft(bus, b.from, b.to, bus.lat(b.to - 1) + 50 * m, bus.lon(b.to - 1)));
    }

    @Test
    public void transitTripWalksWaitsRidesWarnsAndArrives() {
        double lat0 = 40.40, lon0 = 49.85, m = 1 / 111320.0;
        TransitRoute bus = line("65", "bus", "Север", lat0, lon0 + 0.0003, 400, 20);
        double sLat = lat0 - 200 * m, dLat = lat0 + 4000 * m + 100 * m;
        TransitPlanner.Option o = TransitPlanner.plan(java.util.Collections.singletonList(bus), sLat, lon0, dLat, lon0, 3).get(0);
        TransitTrip t = new TransitTrip(o, dLat, lon0, "Отель");
        t.update(sLat, lon0);
        assertEquals(TransitTrip.WALK1, t.phase);
        assertTrue(t.line1, t.line1.startsWith("К остановке"));
        assertEquals("Автобус 65 → Север", t.line2);
        assertTrue(t.line1.length() <= 40);
        // walking along the same street past the stop is not riding
        t.update(bus.lat(o.from) - 100 * m, bus.lon(o.from));
        assertEquals(TransitTrip.WALK1, t.phase);
        t.update(bus.lat(o.from), bus.lon(o.from));
        assertEquals(TransitTrip.WAIT, t.phase);
        assertNotNull(t.takeSay());
        assertNull(t.takeSay()); // said once
        t.update(bus.lat(o.from + 1), bus.lon(o.from + 1));
        assertEquals(TransitTrip.RIDE, t.phase);
        assertTrue(t.line1, t.line1.contains("ещё " + (o.stops() - 1) + " ост."));
        t.update(bus.lat(o.to - 1), bus.lon(o.to - 1));
        assertEquals("Выходите на следующей", t.line1);
        assertEquals("Выходите на следующей", t.takeSay());
        t.update(bus.lat(o.to - 1) + 10 * m, bus.lon(o.to - 1));
        assertNull(t.takeSay()); // warned once
        t.update(bus.lat(o.to), bus.lon(o.to));
        assertEquals(TransitTrip.WALK2, t.phase);
        assertTrue(t.line1.startsWith("Пешком до цели"));
        t.update(dLat, lon0);
        assertEquals(TransitTrip.DONE, t.phase);
        assertEquals("Вы на месте", t.takeSay());
    }

    /** Saved Overpass answer for central Baku (cable thread, 12-2026; © OpenStreetMap contributors, ODbL). */
    private static java.util.List<TransitRoute> baku() throws Exception {
        java.io.File f = new java.io.File("/mnt/project-files/baku_routes_overpass.json");
        org.junit.Assume.assumeTrue(f.exists());
        String json = new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8");
        java.util.List<TransitRoute> net = TransitOsm.parse(json);
        // through the compact stored form, as on the phone
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        java.util.zip.GZIPOutputStream gz = new java.util.zip.GZIPOutputStream(bo);
        TransitOsm.write(net, gz);
        gz.close();
        System.out.println("Baku: " + net.size() + " lines, stored " + bo.size() / 1024 + " KB gzipped");
        return TransitOsm.read(new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(bo.toByteArray())));
    }

    @Test
    public void bakuAirportToIbisNeedsOneChangeViaH1() throws Exception {
        java.util.List<TransitRoute> net = baku();
        assertTrue(net.size() > 380);
        double sLat = 40.4728, sLon = 50.0491, dLat = 40.3827, dLon = 49.8749; // GYD → Ibis
        long t0 = System.currentTimeMillis();
        java.util.List<TransitPlanner.Option> o = TransitPlanner.plan(net, sLat, sLon, dLat, dLon, 3);
        System.out.println("plan " + (System.currentTimeMillis() - t0) + " ms");
        boolean busChange = false;
        for (TransitPlanner.Option x : o) {
            System.out.println(x.label() + " | " + x.route.name(x.from) + " → " + x.route.name(x.to)
                    + (x.change() ? " | " + x.route2.name(x.from2) + " → " + x.route2.name(x.to2) : "")
                    + " | walk " + x.walk1 + "/" + x.walkX + "/" + x.walk2);
            assertTrue(x.change()); // no direct line
            assertEquals("H1", x.route.ref);
            if (!x.route2.metro() && java.util.Arrays.asList("46", "32", "30", "49", "120E").contains(x.route2.ref)) busChange = true;
        }
        assertTrue(busChange);
        // ride it through: walk, H1, change, bus, walk
        TransitPlanner.Option bus = null;
        for (TransitPlanner.Option x : o) if (!x.route2.metro()) bus = x;
        TransitTrip t = new TransitTrip(bus, dLat, dLon, "Ibis");
        t.update(sLat, sLon);
        assertEquals(TransitTrip.WALK1, t.phase);
        t.update(bus.route.lat(bus.from), bus.route.lon(bus.from));
        assertEquals(TransitTrip.WAIT, t.phase);
        t.takeSay();
        for (int i = bus.from + 1; i <= bus.to; i++) t.update(bus.route.lat(i), bus.route.lon(i));
        assertEquals(1, t.leg);
        String say = t.takeSay();
        assertTrue(say, say.startsWith("Выходите. Пересадка"));
        t.update(bus.route2.lat(bus.from2), bus.route2.lon(bus.from2));
        assertEquals(TransitTrip.WAIT, t.phase);
        for (int i = bus.from2 + 1; i <= bus.to2; i++) t.update(bus.route2.lat(i), bus.route2.lon(i));
        assertEquals(TransitTrip.WALK2, t.phase);
        t.update(dLat, dLon);
        assertEquals(TransitTrip.DONE, t.phase);
    }

    @Test
    public void bakuMetroNeverRidesThroughThe28MayNizamiClosure() {
        double lat0 = 40.38, lon0 = 49.85, m = 1 / 111320.0;
        // a metro line «Sahil – 28 May – Nizami – Elmlər» (stops 1.5 km apart) as OSM might still show it
        double[] st = new double[8];
        String[] nm = {"Sahil", "28 May", "Nizami", "Elmlər Akademiyası"};
        for (int i = 0; i < 4; i++) {
            st[2 * i] = lat0 + i * 1500 * m;
            st[2 * i + 1] = lon0;
        }
        TransitRoute metro = new TransitRoute("2", "subway", "Elmlər", -1, st, nm);
        java.util.List<TransitRoute> net = java.util.Collections.singletonList(metro);
        long during = new java.util.GregorianCalendar(2027, 0, 10).getTimeInMillis();
        long after = new java.util.GregorianCalendar(2027, 7, 1).getTimeInMillis();
        // Sahil → Nizami crosses the closed section: nothing; Sahil → 28 May is fine
        assertTrue(TransitPlanner.plan(net, lat0, lon0, lat0 + 3000 * m, lon0, 3, during).isEmpty());
        assertFalse(TransitPlanner.plan(net, lat0, lon0, lat0 + 1500 * m, lon0, 3, during).isEmpty());
        assertFalse(TransitPlanner.plan(net, lat0 + 3000 * m, lon0, lat0 + 4500 * m, lon0, 3, during).isEmpty());
        // after the closure ends it is ridden again
        assertFalse(TransitPlanner.plan(net, lat0, lon0, lat0 + 3000 * m, lon0, 3, after).isEmpty());
        // the cut keeps the open pieces
        java.util.List<TransitRoute> cut = TransitClosures.apply(net, during);
        assertEquals(2, cut.size());
        assertEquals("28 May", cut.get(0).name(cut.get(0).size() - 1));
        assertEquals("Nizami", cut.get(1).name(0));
        // buses at a stop named «28 May» are not affected
        TransitRoute bus = new TransitRoute("5", "bus", "x", -1, st, nm);
        assertEquals(1, TransitClosures.apply(java.util.Collections.singletonList(bus), during).size());
    }

    @Test
    public void positionMarkSitsJustAboveTheMapWindowEdge() {
        float top = 196; // map top under the guidance lines
        for (float h = 400; h <= 700; h += 20) {
            float bottom = MapLayout.bottom(h);
            assertTrue(bottom <= MapLayout.WINDOW_BOTTOM && bottom <= h);
            float me = MapLayout.meRow(top, bottom);
            assertTrue("h " + h, me + MapLayout.MARK_HALF < bottom); // whole mark inside the window
            assertTrue("h " + h, me - MapLayout.MARK_HALF > top);
            assertTrue("h " + h, bottom - me <= Math.max(0.05f * (bottom - top), MapLayout.MARK_HALF + 4) + 0.01f);
            assertTrue(MapLayout.lookRow(top, bottom) < me);
        }
        assertEquals(MapLayout.WINDOW_BOTTOM, MapLayout.bottom(0), 0); // height unknown yet
        float me = MapLayout.meRow(top, MapLayout.bottom(640));
        assertTrue("near y 500: " + me, me > 490 && me < 510); // was 585 of 640, not visible
    }

    @Test
    public void namedStartNearIsHereFarOrNoFixIsOnlyAPreview() {
        long now = 1000000000L;
        double gyd = 40.4728, gydLon = 50.0491;
        // sitting at the airport (terminal ~1 km from the geocoded point): an ordinary route from GPS
        assertEquals(RunRule.HERE, RunRule.decide(gyd, gydLon, 40.4645, 50.0525, now - 3000, now));
        // in another city (Almaty): far, preview only
        assertEquals(RunRule.FAR, RunRule.decide(gyd, gydLon, 43.25, 76.97, now - 3000, now));
        // just over 2 km: far
        assertEquals(RunRule.FAR, RunRule.decide(gyd, gydLon, gyd + 2100 / 111320.0, gydLon, now - 3000, now));
        // no fix, or a stale one: never guessed as "here"
        assertEquals(RunRule.NO_FIX, RunRule.decide(gyd, gydLon, Double.NaN, Double.NaN, 0, now));
        assertEquals(RunRule.NO_FIX, RunRule.decide(gyd, gydLon, 40.4645, 50.0525, now - 10 * 60000, now));
    }

    @Test
    public void houseFirstAddressInAnyOrder() {
        for (String q : new String[] {"дом 38 микрорайон 14 Алматы", "Алматы дом 38 14 микрорайон",
                "14 микрорайон дом 38", "микрорайон 14 дом 38 алматы", "четырнадцатый микрорайон дом тридцать восемь"}) {
            String[] md = AddressWords.microdistrict(AddressWords.normalize(q));
            assertNotNull(q, md);
            assertEquals(q, "14", md[0]);
            assertEquals(q, "38", md[1]);
        }
        String[] md = AddressWords.microdistrict(AddressWords.normalize("7-20"));
        assertEquals("7", md[0]);
        assertEquals("20", md[1]);
    }

    @Test
    public void previewStagesFindRealTurnsOnly() {
        // 500 m north, right turn, 500 m east, gentle curve points in between
        java.util.List<Double> p = new java.util.ArrayList<Double>();
        for (int i = 0; i <= 50; i++) { p.add(40.40 + i * 10 / Geo.M_PER_DEG_LAT); p.add(49.85); }
        double lat = 40.40 + 500 / Geo.M_PER_DEG_LAT;
        double cos = Math.cos(Math.toRadians(lat));
        for (int i = 1; i <= 50; i++) { p.add(lat); p.add(49.85 + i * 10 / (Geo.M_PER_DEG_LAT * cos)); }
        double[] ll = new double[p.size()];
        for (int i = 0; i < ll.length; i++) ll[i] = p.get(i);
        java.util.List<PreviewStages.Stage> st = PreviewStages.forLine(ll, "А", "Б", false);
        assertEquals(3, st.size());
        assertTrue(st.get(1).label, st.get(1).label.startsWith("Направо"));
        assertTrue(Math.abs(st.get(1).heading - 90) < 3);
        java.util.List<PreviewStages.Stage> back = PreviewStages.decode(PreviewStages.encode(st));
        assertEquals(3, back.size());
        assertEquals(st.get(2).label, back.get(2).label);
    }

    @Test
    public void osmAndSharedRouteGivesLineTurnsAndStreets() {
        String xml = "<?xml version='1.0' encoding='UTF-8'?><gpx version=\"1.1\" creator=\"OsmAnd\" xmlns:osmand=\"https://osmand.net\">"
                + "<wpt lat=\"40.3827\" lon=\"49.8749\"><name>Ibis Baku City</name></wpt>"
                + "<trk><trkseg><trkpt lat=\"40.4000\" lon=\"49.8600\"/><trkpt lat=\"40.3950\" lon=\"49.8600\"/>"
                + "<trkpt lat=\"40.3900\" lon=\"49.8600\"/><trkpt lat=\"40.3900\" lon=\"49.8700\"/><trkpt lat=\"40.3827\" lon=\"49.8749\"/>"
                + "<extensions><osmand:route><segment id=\"1\" length=\"3\" startTrkptIdx=\"0\" names=\"0\" types=\"1\"/>"
                + "<segment id=\"2\" length=\"2\" startTrkptIdx=\"2\" turnType=\"TL\" names=\"2\"/></osmand:route>"
                + "<osmand:types><type t=\"name\" v=\"Bülbül prospekti\"/><type t=\"highway\" v=\"primary\"/>"
                + "<type t=\"name\" v=\"Xocalı prospekti\"/></osmand:types></extensions></trkseg></trk></gpx>";
        OsmAndGpx g = OsmAndGpx.parse(xml);
        assertNotNull(g);
        assertEquals(10, g.line.length);
        assertEquals(1, g.turns.size());
        assertEquals("Налево", g.turns.get(0).what);
        assertEquals("Xocalı prospekti", g.turns.get(0).street);
        assertEquals("Ibis Baku City", g.destName);
        java.util.List<PreviewStages.Stage> st = PreviewStages.forTurns(g.line, g.turns, "начало", g.destName, true);
        assertEquals(3, st.size());
        assertTrue(st.get(1).label, st.get(1).label.startsWith("Налево на Xocalı prospekti"));
        assertNull(OsmAndGpx.parse("<gpx></gpx>"));
        assertNotNull(OsmAndGpx.parse(OsmAndGpx.toGpx(g.line, "x")));
    }

    @Test
    public void previewJobsDropOldWorkAndDuplicates() {
        PreviewJobs j = new PreviewJobs();
        int a = j.open(); // Almaty
        assertTrue(j.claim(a, "12038_15592", false));
        assertFalse(j.claim(a, "12038_15592", false)); // asked again while pending: once only
        j.done(a, "12038_15592", true);
        assertFalse(j.claim(a, "12038_15592", false)); // on the glasses already
        assertTrue(j.claim(a, "12038_15592", true)); // the glasses lost it
        j.done(a, "12038_15592", true);
        assertTrue(j.claim(a, "1_1", false)); // queued work of Almaty…
        int b = j.open(); // …replaced by Istanbul
        assertFalse(j.current(a));
        assertFalse(j.claim(a, "2_2", false));
        j.done(a, "1_1", true); // a late finish of the old one changes nothing
        assertEquals(0, j.sentCount());
        assertTrue(j.claim(b, "11420_6084", false));
        j.close(); // closed by a press, or «Сбросить маршрут»
        assertFalse(j.isOpen());
        assertFalse(j.current(b));
        assertFalse(j.claim(b, "11420_6085", false)); // a closed preview never comes back
    }

    @Test
    public void transitousPlanGivesTimetableOptions() throws Exception {
        // Kaliningrad North station → Zelenogradsk: walk, bus 141, walk (polyline: 2 points)
        String line = "_p~iF~ps|U_ulLnnqC";
        assertEquals(4, Transitous.decode(line, 5).length);
        String json = "{\"itineraries\":["
                + "{\"duration\":2700,\"legs\":["
                + "{\"mode\":\"WALK\",\"distance\":120,\"from\":{\"lat\":54.7202,\"lon\":20.4985,\"name\":\"\"},\"to\":{\"lat\":54.7210,\"lon\":20.4990,\"name\":\"Северный вокзал\"}},"
                + "{\"mode\":\"BUS\",\"routeShortName\":\"141\",\"headsign\":\"Зеленоградск\","
                + "\"from\":{\"lat\":54.7210,\"lon\":20.4990,\"name\":\"Северный вокзал\",\"departure\":\"2026-12-28T15:45:00Z\",\"tz\":\"Europe/Kaliningrad\"},"
                + "\"to\":{\"lat\":54.9600,\"lon\":20.4750,\"name\":\"Зеленоградск\"},"
                + "\"intermediateStops\":[{\"lat\":54.80,\"lon\":20.49,\"name\":\"Колосовка\"}]},"
                + "{\"mode\":\"WALK\",\"distance\":300,\"from\":{\"lat\":54.96,\"lon\":20.475,\"name\":\"\"},\"to\":{\"lat\":54.962,\"lon\":20.479,\"name\":\"\"}}]},"
                + "{\"duration\":1800,\"legs\":[{\"mode\":\"CAR\",\"from\":{\"lat\":1,\"lon\":1,\"name\":\"\"},\"to\":{\"lat\":2,\"lon\":2,\"name\":\"\"}}]}"
                + "]}";
        long now = 1798472400000L; // 2026-12-28 15:40 UTC, 5 min before the bus
        java.util.List<TransitPlanner.Option> o = Transitous.parse(json, 3, now);
        assertEquals(1, o.size()); // the car trip is not a transit option
        TransitPlanner.Option a = o.get(0);
        assertEquals("Автобус 141", a.route.title());
        assertEquals(3, a.route.size());
        assertEquals("Колосовка", a.route.name(1));
        assertEquals(120, a.walk1);
        assertEquals(300, a.walk2);
        assertEquals(45, a.minutes);
        assertEquals("17:45", a.depart); // Kaliningrad is UTC+2
        assertTrue(a.label().contains("отпр. 17:45"));
        assertFalse(a.change());
        assertEquals(5, a.waitMin);
        // the same bus seen at 08:00 UTC: an overnight-like wait, still the only trip → kept, marked
        TransitPlanner.Option b = Transitous.parse(json, 3, now - 460 * 60000L).get(0);
        assertTrue(b.label(), b.label().contains("ждать"));
        // the trip time stays the trip's own 45 min: the wait is not in MOTIS duration
        assertTrue(b.label(), b.label().contains("· 45\u00a0мин"));
    }

    @Test
    public void wholeVoiceCommandCarriesTheMode() {
        String[] a = VoiceWords.splitMode("На машине до гостиницы Ибис");
        assertEquals(NavKeys.PROFILE_CAR, a[0]);
        assertEquals("до гостиницы ибис", a[1]);
        assertEquals("гостиница ибис", VoiceWords.destinationOnly(a[1], true));
        String[] b = VoiceWords.splitMode("из аэропорта до гостиницы ибис на автобусе");
        assertEquals(NavKeys.PROFILE_TRANSIT, b[0]);
        String[] ft = AddressWords.fromTo(b[1]);
        assertEquals("аэропорт", ft[0]);
        assertEquals("гостиница ибис", ft[1]);
        String[] c = VoiceWords.splitMode("на транспорте из аэропорта до ибиса");
        assertEquals(NavKeys.PROFILE_TRANSIT, c[0]);
        assertEquals("из аэропорта до ибиса", c[1]);
        String[] d = VoiceWords.splitMode("поеду на такси в аэропорт");
        assertEquals(NavKeys.PROFILE_CAR, d[0]);
        assertEquals("аэропорт", VoiceWords.destinationOnly(d[1], true));
        assertEquals(NavKeys.PROFILE_WALK, VoiceWords.splitMode("пешком до моря")[0]);
        assertEquals(NavKeys.PROFILE_WALK, VoiceWords.splitMode("пешком")[0]);
        assertEquals("", VoiceWords.splitMode("пешком")[1]);
        // place names with such words keep them
        // «пешком до…» typed with «На машине» pressed: the words win; no words, the button
        assertEquals(NavKeys.PROFILE_WALK, VoiceWords.chooseProfile(NavKeys.PROFILE_CAR, VoiceWords.splitMode("пешком до ибиса")[0]));
        assertEquals(NavKeys.PROFILE_CAR, VoiceWords.chooseProfile(NavKeys.PROFILE_CAR, null));
        assertNull(VoiceWords.chooseProfile(null, null));
        assertEquals("", VoiceWords.splitMode("пешком до")[1]); // the rest cut off by the recognizer
        assertEquals("holiday inn самал", VoiceWords.destinationOnly(VoiceWords.splitMode("пешком до holiday inn самал")[1], true));
        assertNull(VoiceWords.splitMode("автовокзал"));
        assertNull(VoiceWords.splitMode("станция метро 28 мая"));
        assertNull(VoiceWords.splitMode("до станции метро"));
        assertNull(VoiceWords.splitMode("гостиница на низами"));
        assertNull(VoiceWords.splitMode("из аэропорта до ибиса"));
        // a spoken start stays a start: «в аэропорту» is not a destination without a mode
        assertNull(VoiceWords.destinationOnly("в аэропорту", false));
        assertEquals("вокзал", VoiceWords.destinationOnly("до вокзала", false));
        assertNull(VoiceWords.destinationOnly("до вокзала от аэропорта", false));
    }

    @Test
    public void offlineBakuPlacesAnswerWithoutNetwork() throws Exception {
        java.io.File f = new java.io.File("navphone/src/main/res/raw/baku_places.bin");
        if (!f.exists()) f = new java.io.File("../navphone/src/main/res/raw/baku_places.bin");
        OfflinePlaces p = OfflinePlaces.load(new java.io.FileInputStream(f));
        assertTrue(p.size() > 1000);
        assertTrue(p.find("баку аэропорт", 3).get(0).name.contains("GYD"));
        assertTrue(p.find("аэропорт", 3).get(0).name.contains("GYD"));
        assertEquals("Железнодорожный вокзал Баку", p.find("баку вокзал", 3).get(0).name);
        assertEquals("Железнодорожный вокзал Баку", p.find("от баку вокзал", 3).get(0).name);
        assertEquals("Ibis Hotel", p.find("гостиница ибис", 3).get(0).name);
        assertTrue(p.find("генджлик молл", 3).get(0).name.toLowerCase().contains("мол"));
        assertTrue(p.find("абвгд несуществующее", 3).isEmpty());
        assertTrue(OfflinePlaces.covers("вокзал", 40.38, 49.85));
        assertFalse(OfflinePlaces.covers("вокзал", 43.65, 51.17)); // Aktau
        assertTrue(OfflinePlaces.covers("баку вокзал", 43.65, 51.17));
    }

    @Test
    public void cyrillicNamesGetLatinSpellings() {
        assertEquals("ibis", AddressWords.latinForms("ибис").get(0));
        assertTrue(AddressWords.latinForms("генджлик молл").contains("ganjlik mall"));
        assertTrue(AddressWords.latinForms("гянджлик молл").contains("ganjlik mall"));
        assertTrue(AddressWords.latinForms("генджлик молл").contains("genclik mall"));
        assertTrue(AddressWords.latinForms("генджлик молл").contains("genjlik mall"));
        assertTrue(AddressWords.latinForms("holiday inn").isEmpty());
    }

    @Test
    public void busyServersAreNotAskedAtAll() {
        ServerPicker p = new ServerPicker("a", "b");
        p.result("a", 429, 0);
        assertEquals(java.util.Arrays.asList("b"), p.available(1000));
        p.result("b", -1, 0);
        assertTrue(p.allBusy(1000));
        assertFalse(p.allBusy(ServerPicker.PAUSE_MS + 1));
    }

    @Test
    public void osmAndPlanFromElsewhereIsNotFollowed() {
        // phone in Almaty, OsmAnd's plan in Baku: 22,344 m left, ~2,200 km straight → a plan
        assertFalse(OsmAndPlanRule.startsHere(43.2510, 76.9600, 40.3827, 49.8749, 22344));
        // following from here: 1.2 km left, 900 m straight
        assertTrue(OsmAndPlanRule.startsHere(43.2510, 76.9600, 43.2591, 76.9600, 1200));
        // just off the route start (GPS noise, yard): still his
        assertTrue(OsmAndPlanRule.startsHere(43.2510, 76.9600, 43.2510, 76.9650, 100));
        // nothing to compare: not ignored
        assertTrue(OsmAndPlanRule.startsHere(Double.NaN, 0, 40.38, 49.87, 22344));
        assertTrue(OsmAndPlanRule.startsHere(43.25, 76.96, 40.38, 49.87, -1));
    }

    @Test
    public void busyServerIsSkippedForAWhile() {
        ServerPicker p = new ServerPicker("coffee", "de", "kumi");
        assertEquals(Arrays.asList("coffee", "de", "kumi"), p.order(0));
        p.result("coffee", 504, 0);
        p.result("kumi", 504, 10);
        assertEquals(Arrays.asList("de", "coffee", "kumi"), p.order(1000)); // straight to the free one
        p.result("de", 200, 1000);
        assertEquals("de", p.order(2000).get(0));
        assertEquals(Arrays.asList("coffee", "de", "kumi"), p.order(ServerPicker.PAUSE_MS + 20)); // rested
        p.result("de", -1, 0); // no answer
        assertEquals("coffee", p.order(5).get(0));
    }

    @Test
    public void englishVoiceCommands() {
        assertEquals(NavKeys.PROFILE_CAR, VoiceWords.splitMode("by car to the Ibis hotel")[0]);
        assertEquals("ibis hotel", VoiceWords.destinationOnly(VoiceWords.splitMode("by car to the Ibis hotel")[1], true));
        String[] w = VoiceWords.splitMode("take me to the airport on foot");
        assertEquals(NavKeys.PROFILE_WALK, w[0]);
        assertEquals("airport", VoiceWords.destinationOnly(w[1], true));
        assertEquals(NavKeys.PROFILE_TRANSIT, VoiceWords.splitMode("from the airport to Ibis hotel by bus")[0]);
        String[] ft = AddressWords.fromTo("from the airport to the ibis hotel in baku");
        assertEquals("airport", ft[0]);
        assertEquals("ibis hotel", ft[1]);
        assertEquals("baku", ft[2]);
        assertTrue(VoiceWords.isHere("from here"));
        assertTrue(VoiceWords.isHere("My location"));
        assertFalse(VoiceWords.isHere("Hilton hotel"));
        assertEquals(0, VoiceWords.parseChoice("yes", 3));
        assertEquals(1, VoiceWords.parseChoice("the second one", 3));
        assertEquals(VoiceWords.CANCEL, VoiceWords.parseChoice("no", 3));
        assertEquals(NavKeys.PROFILE_BIKE, VoiceWords.parseMode("by bike"));
        assertEquals(NavKeys.PROFILE_CAR, VoiceWords.parseMode("driving"));
        assertEquals(NavKeys.PROFILE_TRANSIT, VoiceWords.parseMode("bus"));
        assertNull(VoiceWords.parseMode("on foot, by bike, by car, or by transit?"));
        // Russian still works alongside
        assertEquals(NavKeys.PROFILE_CAR, VoiceWords.splitMode("на машине до гостиницы ибис")[0]);
    }

    @Test
    public void languageSwitch() {
        try {
            Lang.english = true;
            assertEquals("1.5\u00a0km", Fmt.distance(1500));
            assertEquals("left", Maneuver.text(Maneuver.TL, 0));
            assertEquals("en-US", Lang.speechTag());
        } finally {
            Lang.english = false;
        }
        assertEquals("налево", Maneuver.text(Maneuver.TL, 0));
    }

    /** Head bob of walking: about 2 steps a second, ±2 m/s² vertical. */
    private static void walkShake(HeadingFusion f, long t) {
        f.onMotion(0.3, 2 * Math.sin(t * 2 * Math.PI / 500.0), 0.2, t);
    }

    @Test
    public void stillGlassesIgnoreFakeIndoorWalk() {
        // 01-02 13:42 replay: glasses and phone lying still, GPS says 3-6 km/h, acc 13-15 m
        HeadingFusion f = new HeadingFusion();
        int[][] gps = {{63, 3, 13}, {66, 4, 13}, {72, 6, 14}, {56, 3, 14}, {43, 4, 14}, {43, 3, 15}, {40, 3, 15},
                {15, 4, 14}, {19, 3, 14}, {22, 5, 14}, {57, 4, 14}, {44, 3, 14}, {32, 4, 14}, {53, 5, 14}, {63, 4, 14}};
        long t = 0;
        for (int i = 0; i < 4000; i += 100) {
            f.onHead(-90, i);
            f.onMotion(0.02, -0.03, 0.01, i); // sensor noise only
            if (i % 500 == 0) f.onPhoneCompass(80, i);
        }
        assertEquals(80, f.heading(HeadingFusion.MODE_HEAD, 4000));
        f.takeEvent(); // the compass alignment
        t = 4000;
        for (int k = 0; k < 40; k++) {
            int[] g = gps[k % gps.length];
            for (int j = 0; j < 10; j++) {
                t += 100;
                f.onHead(-90, t);
                f.onMotion(0.02, -0.03, 0.01, t);
            }
            f.onCourse(g[0], g[1], g[2], t);
            assertNull(f.takeEvent());
        }
        assertEquals(80, f.heading(HeadingFusion.MODE_HEAD, t));
        assertTrue(f.debug().contains("motion=0.0"));
        // the same numbers while really walking: still too little distance for 14 m accuracy in 5 s,
        // but 25 s of steps in one direction align
        HeadingFusion w = new HeadingFusion();
        long u = 0;
        for (; u <= 30000; u += 100) {
            w.onHead(-90, u);
            walkShake(w, u);
            if (u % 1000 == 0) w.onCourse(50, 4, 14, u);
            if (u == 8000) assertEquals(50, w.heading(HeadingFusion.MODE_HEAD, u)); // course only, no offset yet
        }
        assertEquals(50, w.heading(HeadingFusion.MODE_HEAD, 30000));
        assertEquals(HeadingFusion.SRC_HEAD, w.source());
        assertTrue(w.takeEvent().startsWith("align gps course=50"));
        // a car on a smooth road: no steps, but 40 km/h with 5 m accuracy
        HeadingFusion c = new HeadingFusion();
        for (long v = 0; v <= 8000; v += 100) {
            c.onHead(0, v);
            c.onMotion(0.1, 0.1, 0.1, v);
            if (v % 1000 == 0) c.onCourse(200, 40, 5, v);
        }
        c.onHead(0, 8000);
        assertEquals(200, c.heading(HeadingFusion.MODE_HEAD, 8000));
        assertEquals(HeadingFusion.SRC_HEAD, c.source());
    }
}
