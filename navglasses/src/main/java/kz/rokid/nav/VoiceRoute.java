package kz.rokid.nav;

import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;

import kz.rokid.navshared.Fmt;
import kz.rokid.navshared.NavKeys;
import kz.rokid.navshared.NavMessage;
import kz.rokid.navshared.VoiceWords;

/**
 * Voice route dialog: "Куда?" → the phone looks the place up → confirm the place →
 * "Пешком, на машине или на транспорте?" → the phone starts the route.
 * Every step can also be answered with the ring: wheel = choose, press = confirm, Back = stop.
 */
final class VoiceRoute implements VoiceInput.Listener {

    interface Host {
        void voiceChanged();

        /** The dialog picked walk or drive; the activity switches the HUD mode. */
        void voiceSetMode(String profile);

        /** One shared route for glasses and OsmAnd (menu «Маршрут»). */
        boolean sharedRoute();
    }

    private int goAttempt;
    private boolean timedOut;
    private static final int IDLE = 0, ASK_PLACE = 1, SEARCH = 2, PICK = 3, ASK_MODE = 4, START = 5, RESULT = 6,
            CONFIRM_FAR = 7;
    /** Places farther than this need an explicit "да". */
    private static final int FAR_M = 50000;
    private static final String[] MODE_ITEMS = {"Пешком", "На велосипеде", "На машине", "Транспорт"};
    private static final String[] MODE_PROFILES = {NavKeys.PROFILE_WALK, NavKeys.PROFILE_BIKE, NavKeys.PROFILE_CAR,
            NavKeys.PROFILE_TRANSIT};

    private final Handler main = new Handler(Looper.getMainLooper());
    private final PhoneLink link;
    private final VoiceInput voice;
    private final Speaker speaker;
    private final Host host;
    private int state = IDLE;
    /** When the current choice appeared; a press right after it is a stray one and ignored. */
    private long shownAt;
    private static final long STRAY_MS = 1200;
    private static final String AGAIN = "Сказать заново";
    private static final String OSMAND_ITEM = "Пусть OsmAnd найдёт сам (без проверки)";
    private int misses;
    private String query;
    /** Last spoken prompt, to drop the mic hearing our own speaker. */
    private String lastPrompt = "";
    private final List<String[]> places = new ArrayList<String[]>(); // name, address, lat, lon, dist

    // what NavView shows
    String title = "";
    String status = "";
    final List<String> items = new ArrayList<String>();
    int sel;
    boolean listening;

    VoiceRoute(PhoneLink link, VoiceInput voice, Speaker speaker, Host host) {
        this.link = link;
        this.voice = voice;
        this.speaker = speaker;
        this.host = host;
    }

    boolean isOpen() {
        return state != IDLE;
    }

    void start() {
        stopAudio();
        state = ASK_PLACE;
        misses = 0;
        places.clear();
        title = "Куда?";
        items.clear();
        status = "";
        askAndListen("Куда?");
    }

    void close() {
        stopAudio();
        state = IDLE;
        host.voiceChanged();
    }

    // ---- ring -----------------------------------------------------------------------------

    void onWheel(int dir) {
        if (items.isEmpty() || (state != PICK && state != ASK_MODE && state != CONFIRM_FAR)) return;
        stopAudio();
        sel = (sel + dir + items.size()) % items.size();
        status = "нажмите, чтобы выбрать";
        host.voiceChanged();
    }

    void onOk() {
        if ((state == PICK || state == ASK_MODE || state == CONFIRM_FAR)
                && System.currentTimeMillis() - shownAt < STRAY_MS) {
            android.util.Log.i("NavVoice", "stray press ignored in state " + state);
            return;
        }
        android.util.Log.i("NavVoice", "press: state " + state + ", item " + sel);
        switch (state) {
            case ASK_PLACE:
                if (!listening) start(); // retry after an error
                break;
            case PICK:
                stopAudio();
                if (sel < items.size() && AGAIN.equals(items.get(sel))) start();
                else if (sel < items.size() && OSMAND_ITEM.equals(items.get(sel))) choosePlace(places.size());
                else choosePlace(sel);
                break;
            case ASK_MODE:
                stopAudio();
                chooseMode(sel);
                break;
            case CONFIRM_FAR:
                stopAudio();
                if (sel == 0) confirmedPlace();
                else start();
                break;
            case RESULT:
                close();
                break;
            default:
                break;
        }
    }

    // ---- phone ----------------------------------------------------------------------------

    void onPlaces(NavMessage m) {
        if (state != SEARCH) return;
        places.clear();
        int n = m.getInt(NavKeys.COUNT, 0);
        for (int i = 0; i < n; i++) {
            places.add(new String[] {m.get(NavKeys.placeName(i), "?"), m.get(NavKeys.placeAddress(i), ""),
                    m.get(NavKeys.placeLat(i), "0"), m.get(NavKeys.placeLon(i), "0"),
                    m.get(NavKeys.placeDist(i), "-1")});
        }
        state = PICK;
        misses = 0;
        items.clear();
        for (String[] p : places) {
            int d = parse(p[4]);
            String city = p[1] == null || p[1].length() == 0 ? "" : " · " + p[1];
            items.add(p[0] + city + (d >= 0 ? " · " + Fmt.distance(d) : ""));
        }
        sel = 0;
        shownAt = System.currentTimeMillis();
        String err = m.get(NavKeys.ERROR);
        android.util.Log.i("NavVoice", "places for «" + query + "»: " + places.size() + (err != null ? ", " + err : ""));
        if (places.isEmpty()) {
            // nothing to confirm: never preselect a route; OsmAnd's blind search only when offline
            title = "Не нашёл: " + query;
            if (err != null) items.add(OSMAND_ITEM);
            items.add(AGAIN);
            sel = items.size() - 1;
            status = err != null ? err : "скажите адрес иначе";
            host.voiceChanged();
            speaker.say("Не нашёл. Скажите иначе.", null);
            return;
        }
        String nt = m.get(NavKeys.NOTE);
        title = nt != null ? nt : places.size() == 1 ? "Это место?" : "Какое место?";
        int d0 = parse(places.get(0)[4]);
        String far = d0 > FAR_M ? ", это далеко, " + Fmt.distance(d0) : "";
        String ask = places.size() == 1 ? places.get(0)[0] + far + ". Это оно?" : "Нашёл " + places.size() + ". Какое?";
        askAndListen(nt != null ? nt + " " + ask : ask);
    }

    void onGoResult(NavMessage m) {
        // a late answer after our own timeout still counts: the route may well be built
        String rq = m.get(NavKeys.REQUEST, "");
        if (rq.length() > 0 && !rq.equals(String.valueOf(goAttempt))) {
            android.util.Log.i("NavVoice", "go result for old request " + rq + " ignored");
            return;
        }
        if (state != START && !(state == RESULT && timedOut)) {
            android.util.Log.i("NavVoice", "go result ignored in state " + state);
            return;
        }
        android.util.Log.i("NavVoice", "go " + goAttempt + " result " + m.getBool(NavKeys.OK) + (timedOut ? " (late)" : ""));
        timedOut = false;
        state = RESULT;
        items.clear();
        boolean ok = m.getBool(NavKeys.OK);
        title = ok ? "Маршрут построен" : "Не получилось";
        status = m.get(NavKeys.TEXT, "");
        host.voiceChanged();
        speaker.say(ok ? "Маршрут построен" : "Не получилось", null);
        if (ok) {
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (state == RESULT) close();
                }
            }, 4000);
        }
    }

    // ---- voice ----------------------------------------------------------------------------

    @Override
    public void onHeard(String text) {
        listening = false;
        android.util.Log.i("NavVoice", "heard in state " + state + ": «" + text + "»");
        if (state != ASK_PLACE && VoiceWords.isEcho(text, lastPrompt)) {
            android.util.Log.i("NavVoice", "echo of our prompt, listening again");
            retry("", null);
            return;
        }
        if (state == ASK_PLACE) {
            query = text;
            state = SEARCH;
            title = "Ищу: " + text;
            status = "телефон ищет адрес…";
            host.voiceChanged();
            if (!link.send(new NavMessage(NavMessage.TYPE_FIND).put(NavKeys.QUERY, text))) {
                failed("Нет связи с телефоном");
            }
        } else if (state == PICK) {
            int c = VoiceWords.parseChoice(text, places.size());
            if (c == VoiceWords.CANCEL) {
                close();
            } else if (c >= 0) {
                choosePlace(c);
            } else {
                retry("не понял: «" + text + "»", "Скажите да, или номер");
            }
        } else if (state == CONFIRM_FAR) {
            int c = VoiceWords.parseChoice(text, 1);
            // only a clear "да" goes on; anything else is not a yes
            if (c == 0) confirmedPlace();
            else if (c == VoiceWords.CANCEL) start();
            else retry("не понял: «" + text + "»", "Скажите да или нет");
        } else if (state == ASK_MODE) {
            String p = VoiceWords.parseMode(text);
            int i = -1;
            for (int k = 0; k < MODE_PROFILES.length; k++) if (MODE_PROFILES[k].equals(p)) i = k;
            if (i >= 0) chooseMode(i);
            else retry("не понял: «" + text + "»", "Пешком, велосипед, машина или транспорт?");
        }
    }

    @Override
    public void onVoiceError(String message) {
        listening = false;
        if (state == ASK_PLACE) {
            status = message + " · нажмите, чтобы повторить";
            host.voiceChanged();
        } else if (state == PICK || state == ASK_MODE || state == CONFIRM_FAR) {
            retry(message, null);
        }
    }

    // ---- steps ----------------------------------------------------------------------------

    private void choosePlace(int i) {
        if (i >= places.size()) {
            // last item: let OsmAnd search the words itself
            places.clear();
        } else {
            String[] p = places.get(i);
            places.clear();
            places.add(p);
            int d = parse(p[4]);
            if (d > FAR_M) {
                state = CONFIRM_FAR;
                shownAt = System.currentTimeMillis();
                misses = 0;
                title = "Далеко: " + Fmt.distance(d);
                items.clear();
                items.add("Да, " + p[0] + (p[1].length() > 0 ? ", " + p[1] : ""));
                items.add("Нет, сказать заново");
                sel = 1; // the safe choice is preselected
                askAndListen((p[1].length() > 0 ? p[1] + ", " : "") + Fmt.distance(d) + ". Точно туда?");
                return;
            }
        }
        confirmedPlace();
    }

    private void confirmedPlace() {
        android.util.Log.i("NavVoice", "place confirmed: " + (places.isEmpty() ? "OsmAnd «" + query + "»" : places.get(0)[0]));
        state = ASK_MODE;
        shownAt = System.currentTimeMillis();
        misses = 0;
        title = places.isEmpty() ? "OsmAnd: «" + query + "»" : places.get(0)[0];
        items.clear();
        for (String s : MODE_ITEMS) items.add(s);
        sel = 0;
        askAndListen("Пешком, на велосипеде, на машине, или на транспорте?");
    }

    private void chooseMode(int i) {
        String profile = MODE_PROFILES[i];
        android.util.Log.i("NavVoice", "mode " + profile + ", go");
        if (i < 3) host.voiceSetMode(profile);
        NavMessage go = new NavMessage(NavMessage.TYPE_GO).put(NavKeys.PROFILE, profile);
        if (places.isEmpty()) {
            go.put(NavKeys.QUERY, query);
        } else {
            String[] p = places.get(0);
            go.put(NavKeys.NAME, p[0]).put(NavKeys.LAT, p[2]).put(NavKeys.LON, p[3]);
        }
        state = START;
        items.clear();
        title = MODE_ITEMS[i] + ": строю маршрут…";
        status = "";
        host.voiceChanged();
        timedOut = false;
        final int attempt = ++goAttempt;
        go.put(NavKeys.REQUEST, String.valueOf(attempt));
        go.put(NavKeys.SHARED, host.sharedRoute());
        if (!link.send(go)) failed("Нет связи с телефоном");
        // the phone waits up to ~2 + 24 s for OsmAnd; a stale timer of an earlier attempt
        // must not fail this one
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (state == START && attempt == goAttempt) {
                    android.util.Log.i("NavVoice", "go " + attempt + " timed out");
                    failed("Телефон не ответил");
                    timedOut = true;
                }
            }
        }, 45000);
    }

    private void failed(String why) {
        state = RESULT;
        items.clear();
        title = "Не получилось";
        status = why;
        host.voiceChanged();
    }

    /** Wrong or no answer: ask once more, then leave the choice to the ring. */
    private void retry(String why, String prompt) {
        status = why;
        if (++misses >= 2) {
            status = (why.isEmpty() ? "" : why + " · ") + "выберите листанием и нажатием";
            host.voiceChanged();
            return;
        }
        if (prompt != null) askAndListen(prompt);
        else listenNow();
    }

    private void askAndListen(String prompt) {
        listening = false;
        lastPrompt = prompt;
        host.voiceChanged();
        final int at = state;
        speaker.say(prompt, new Runnable() {
            @Override
            public void run() {
                // let the speaker's tail fade before the mic opens
                main.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (state == at) listenNow();
                    }
                }, 500);
            }
        });
    }

    private void listenNow() {
        listening = true;
        if (state == ASK_PLACE) status = "говорите…";
        host.voiceChanged();
        voice.listen(this);
    }

    private void stopAudio() {
        speaker.stop();
        voice.cancel();
        listening = false;
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
