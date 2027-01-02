package kz.rokid.navshared;

/**
 * A trip by one line or two (one change), step by step: walk to the boarding stop → wait →
 * ride (stops left, "get off at the next one" one stop before) → [walk to the second line →
 * wait → ride] → walk to the destination. Pure logic, fed with positions; the bridge sends
 * {@link #line1}/{@link #line2} to the glasses and speaks {@link #takeSay()}.
 */
public final class TransitTrip {

    public static final int WALK1 = 0, WAIT = 1, RIDE = 2, WALK2 = 3, DONE = 4;
    /** At the stop: this close to it. */
    private static final double AT_STOP_M = 35;
    /** On board: moved this far along the stop line from the boarding stop. */
    private static final double RIDING_M = 80, ON_LINE_M = 80; // stops joined by straight lines: curves stray
    private static final double ARRIVED_M = 30;

    public final TransitPlanner.Option option;
    public final double destLat, destLon;
    public final String destName;
    private final TransitRoute[] lines;
    private final int[] from, to;
    private final double[][] rideLine;
    private final double[] rideLen;
    public int phase = WALK1;
    /** Current line: 0, or 1 after the change. */
    public int leg;
    public String line1 = "", line2 = "";
    /** Rough time and distance left, for the top line. */
    public int leftM = -1, leftS = -1;
    private String say;
    private boolean warned;

    public TransitTrip(TransitPlanner.Option option, double destLat, double destLon, String destName) {
        this.option = option;
        this.destLat = destLat;
        this.destLon = destLon;
        this.destName = destName == null ? "" : destName;
        int n = option.change() ? 2 : 1;
        lines = new TransitRoute[n];
        from = new int[n];
        to = new int[n];
        lines[0] = option.route;
        from[0] = option.from;
        to[0] = option.to;
        if (n == 2) {
            lines[1] = option.route2;
            from[1] = option.from2;
            to[1] = option.to2;
        }
        rideLine = new double[n][];
        rideLen = new double[n];
        for (int i = 0; i < n; i++) {
            rideLine[i] = lines[i].line(from[i], to[i]);
            rideLen[i] = Polyline.length(rideLine[i]);
        }
    }

    /** The line being used now (or next). */
    public TransitRoute line() {
        return lines[leg];
    }

    public String board() {
        return stopName(lines[leg], from[leg]);
    }

    public String exit() {
        return stopName(lines[leg], to[leg]);
    }

    public int stops() {
        return to[leg] - from[leg];
    }

    private static String stopName(TransitRoute r, int i) {
        String n = r.name(i);
        return n == null || n.isEmpty() ? Lang.t("остановка ", "stop ") + (i + 1) : n;
    }

    /** "Автобус 65 → Хатаи". */
    public String lineTitle() {
        TransitRoute r = lines[leg];
        return r.title() + (r.to.isEmpty() ? "" : " → " + r.to);
    }

    private static double speed(TransitRoute r) {
        return r.metro() ? 10 : 5;
    }

    /** Ride from the boarding stop of leg {@code i} onwards, walks included, in metres and seconds. */
    private double restM(int i) {
        double m = 0;
        for (int k = i; k < lines.length; k++) m += rideLen[k];
        return m + (lines.length == 2 && i == 0 ? option.walkX : 0) + option.walk2;
    }

    private double restS(int i) {
        double s = 0;
        for (int k = i; k < lines.length; k++) s += rideLen[k] / speed(lines[k]);
        return s + ((lines.length == 2 && i == 0 ? option.walkX : 0) + option.walk2) / 1.25;
    }

    /** What to say now (once), or null. */
    public String takeSay() {
        String s = say;
        say = null;
        return s;
    }

    public void update(double lat, double lon) {
        TransitRoute r = lines[leg];
        double dBoard = Geo.distance(lat, lon, r.lat(from[leg]), r.lon(from[leg]));
        double dExit = Geo.distance(lat, lon, r.lat(to[leg]), r.lon(to[leg]));
        double dDest = Geo.distance(lat, lon, destLat, destLon);
        double along = Polyline.project(rideLine[leg], lat, lon);
        double[] p = Polyline.pointAt(rideLine[leg], along);
        boolean onLine = Geo.distance(lat, lon, p[0], p[1]) < ON_LINE_M;
        // on board: moving along the line past the boarding stop (from WALK1 only when the
        // stop was clearly passed in a vehicle, so a walk along the same street does not count)
        if (onLine && (phase == WAIT && along > RIDING_M || phase == WALK1 && along > 250 && dBoard > 250)) {
            phase = RIDE;
        }
        if (phase == WALK1 && dBoard < AT_STOP_M) {
            phase = WAIT;
            say = Lang.t("Остановка ", "Stop ") + board() + Lang.t(". Ждите: ", ". Wait for: ") + r.title().toLowerCase(java.util.Locale.ROOT);
        }
        if (phase == RIDE) {
            int left = TransitPlanner.stopsLeft(r, from[leg], to[leg], lat, lon);
            if (left <= 0 || dExit < AT_STOP_M && along > rideLen[leg] - 60) {
                if (leg + 1 < lines.length) {
                    leg++;
                    phase = WALK1;
                    warned = false;
                    String s = Lang.t("Выходите. Пересадка: ", "Get off. Change to: ") + lines[leg].title().toLowerCase(java.util.Locale.ROOT);
                    say = null;
                    update(lat, lon); // the change walk may be zero metres: at the stop already
                    say = say == null ? s : s + ". " + say;
                    return;
                }
                phase = WALK2;
                say = Lang.t("Выходите. Дальше пешком", "Get off. Walk on");
            } else if (left == 1 && !warned) {
                warned = true;
                say = Lang.t("Выходите на следующей", "Get off at the next stop");
            }
        }
        if (phase == WALK2 && dDest < ARRIVED_M) {
            phase = DONE;
            say = Lang.t("Вы на месте", "You have arrived");
        }
        switch (phase) {
            case WALK1:
                line1 = (leg > 0 ? Lang.t("Пересадка: к «", "Change: to «") : Lang.t("К остановке «", "To the stop «")) + board() + "» · " + Fmt.distance((int) Math.round(dBoard));
                line2 = lineTitle();
                leftM = (int) Math.round(dBoard + restM(leg));
                leftS = (int) Math.round(dBoard / 1.25 + restS(leg));
                break;
            case WAIT:
                line1 = Lang.t("Ждите: ", "Wait for: ") + lineTitle();
                line2 = Lang.t("ехать ", "ride ") + stops() + Lang.t(" ост. · выход «", " stops · get off «") + exit() + "»"
                        + (r.intervalMin > 0 ? Lang.t(" · раз в ~", " · every ~") + r.intervalMin + Lang.t("\u00a0мин", "\u00a0min") : "");
                leftM = (int) Math.round(restM(leg));
                leftS = (int) Math.round(restS(leg));
                break;
            case RIDE: {
                int left = Math.max(1, TransitPlanner.stopsLeft(r, from[leg], to[leg], lat, lon));
                line1 = left == 1 ? Lang.t("Выходите на следующей", "Get off at the next stop") : r.title() + Lang.t(" · ещё ", " · ") + left + Lang.t(" ост.", " stops left");
                line2 = Lang.t("Выход: «", "Get off: «") + exit() + "»" + (leg + 1 < lines.length ? Lang.t(" · пересадка", " · change") : "");
                double rest = Math.max(0, rideLen[leg] - along);
                leftM = (int) Math.round(rest + restM(leg) - rideLen[leg]);
                leftS = (int) Math.round(rest / speed(r) + restS(leg) - rideLen[leg] / speed(r));
                break;
            }
            case WALK2:
                line1 = Lang.t("Пешком до цели · ", "Walk to the goal · ") + Fmt.distance((int) Math.round(dDest));
                line2 = destName;
                leftM = (int) Math.round(dDest);
                leftS = (int) Math.round(dDest * 1.3 / 1.25);
                break;
            default:
                line1 = Lang.t("Вы на месте", "You have arrived");
                line2 = destName;
                leftM = 0;
                leftS = 0;
                break;
        }
    }
}
