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

        /** Own public transport trips (menu «Транспорт»); false = Google Maps as up to 0.6.11. */
        boolean ownTransit();

        /** A far start: the route only as a still preview (start point, text); closes with a tap. */
        void voicePreview(double startLat, double startLon, String text, String stages, String why);
    }

    private int goAttempt;
    private boolean timedOut;
    private static final int IDLE = 0, ASK_PLACE = 1, SEARCH = 2, PICK = 3, ASK_MODE = 4, START = 5, RESULT = 6,
            CONFIRM_FAR = 7, ASK_FROM = 8, PICK_TRANSIT = 9;
    private static final String GOOGLE_ITEM = "Google Карты на телефоне";
    private static final String HERE = "Моё местоположение";
    private static final String SAY_FROM = "Сказать другое место";
    /** Silence in «Откуда» = from here (Dmitry agreed 12-28: tap at once, ~5 s silence). */
    private static final long FROM_SILENCE_MS = 5000;
    /** Start chosen in «Откуда»; null = the current position. */
    private String[] from;
    private boolean pickingFrom;
    /** "из X до Y" said in «Откуда»: Y is searched by itself once X is confirmed. */
    private String pendingTo;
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
    /** In a typed dialog the «again» item closes it: new words are typed on the phone. */
    private static final String TYPED_AGAIN = "Закрыть: ввести заново на телефоне";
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
    /** First dialog row shown (a long message pages with swipes). */
    int scroll;

    VoiceRoute(PhoneLink link, VoiceInput voice, Speaker speaker, Host host) {
        this.link = link;
        this.voice = voice;
        this.speaker = speaker;
        this.host = host;
    }

    boolean isOpen() {
        return state != IDLE;
    }

    /** «Откуда?»: a tap or ~5 s of silence = from here; spoken words = another start. */
    void start() {
        stopAudio();
        typedProfile = null;
        typed = false;
        state = ASK_FROM;
        from = null;
        pickingFrom = false;
        pendingTo = null;
        misses = 0;
        places.clear();
        title = "Откуда?";
        items.clear();
        items.add(HERE);
        items.add(SAY_FROM);
        sel = 0;
        shownAt = System.currentTimeMillis();
        status = "нажмите: отсюда · или скажите место";
        askAndListen("Откуда?");
    }

    /**
     * Words typed on the phone: the same dialog as spoken words, without the microphone for
     * the place. «от X до Y» asks for nothing more; a pressed mode skips the mode question.
     */
    void typed(String text, String profile) {
        if (text == null || text.trim().length() == 0) return;
        stopAudio();
        from = null;
        pickingFrom = false;
        pendingTo = null;
        misses = 0;
        places.clear();
        items.clear();
        lastPrompt = "";
        typedProfile = profile != null && profile.length() > 0 ? profile : null;
        typed = true; // typed: never opens the microphone, choices by swipe/ring and press
        android.util.Log.i("NavVoice", "typed on the phone: «" + text + "»" + (typedProfile != null ? ", " + typedProfile : ""));
        state = kz.rokid.navshared.AddressWords.fromTo(text) != null ? ASK_FROM : ASK_PLACE;
        onHeard(text.trim());
    }

    /** The dialog came from text typed on the phone: no listening until it closes. */
    private boolean typed;

    /** Mode of the route asked for; applied to the layout when the route is built (not a preview). */
    private String goMode;

    /** Mode pressed on the phone for a typed route, or said in the phrase; null = ask. */
    private String typedProfile;

    private static String modeName(String profile) {
        if (NavKeys.PROFILE_CAR.equals(profile)) return "на машине";
        if (NavKeys.PROFILE_BIKE.equals(profile)) return "на велосипеде";
        if (NavKeys.PROFILE_TRANSIT.equals(profile)) return "транспорт";
        return "пешком";
    }

    private void askTo() {
        stopAudio();
        if (pendingTo != null) {
            // said already in the one phrase: search it now
            String to = pendingTo;
            pendingTo = null;
            pickingFrom = false;
            places.clear();
            items.clear();
            state = ASK_PLACE;
            onHeard(to);
            return;
        }
        state = ASK_PLACE;
        pickingFrom = false;
        misses = 0;
        places.clear();
        title = from == null ? "Куда?" : "Куда? (от: " + from[0] + ")";
        items.clear();
        status = "";
        askAndListen("Куда?");
    }

    private void fromHere(String why) {
        android.util.Log.i("NavVoice", "from: here (" + why + ")");
        from = null;
        askTo();
    }

    void close() {
        stopAudio();
        if (state == SEARCH) link.send(new NavMessage(NavMessage.TYPE_FIND).put(NavKeys.QUERY, "")); // stop its search
        typed = false;
        state = IDLE;
        changed();
    }

    // ---- ring -----------------------------------------------------------------------------

    void onWheel(int dir) {
        if (items.isEmpty() && state != IDLE) {
            // nothing to choose: a swipe pages a long message
            scroll = Math.max(0, scroll + dir);
            host.voiceChanged();
            return;
        }
        if (items.isEmpty() || (state != PICK && state != ASK_MODE && state != CONFIRM_FAR && state != ASK_FROM
                && state != PICK_TRANSIT)) return;
        stopAudio();
        sel = (sel + dir + items.size()) % items.size();
        status = "нажмите, чтобы выбрать";
        changed();
    }

    void onOk() {
        if ((state == PICK || state == ASK_MODE || state == CONFIRM_FAR || state == ASK_FROM || state == PICK_TRANSIT)
                && System.currentTimeMillis() - shownAt < STRAY_MS) {
            android.util.Log.i("NavVoice", "stray press ignored in state " + state);
            return;
        }
        android.util.Log.i("NavVoice", "press: state " + state + ", item " + sel);
        switch (state) {
            case ASK_FROM:
                if (sel == 1) {
                    // say another place: listen again (silence no longer means "here")
                    stopAudio();
                    misses = 0;
                    status = "говорите, откуда…";
                    listenNow();
                } else {
                    stopAudio();
                    fromHere("tap");
                }
                break;
            case ASK_PLACE:
                if (typed) close();
                else if (!listening) start(); // retry after an error
                break;
            case PICK:
                stopAudio();
                if (sel < items.size() && HERE.equals(items.get(sel))) fromHere("picked");
                else if (sel < items.size() && (AGAIN.equals(items.get(sel)) || TYPED_AGAIN.equals(items.get(sel)))) {
                    if (typed) close(); // typed: new words come from the phone, never the mic
                    else if (pickingFrom) start();
                    else askTo();
                }
                else if (sel < items.size() && OSMAND_ITEM.equals(items.get(sel))) choosePlace(places.size());
                else choosePlace(sel);
                break;
            case ASK_MODE:
                stopAudio();
                chooseMode(sel);
                break;
            case PICK_TRANSIT:
                stopAudio();
                chooseTransit(sel);
                break;
            case CONFIRM_FAR:
                stopAudio();
                if (sel == 0) confirmedPlace();
                else if (typed) close();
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

    /** Lines that go there directly (phone found them in OSM); the last item is Google Maps. */
    void onTransitOptions(NavMessage m) {
        String rq = m.get(NavKeys.REQUEST, "");
        if (state != START || !rq.equals(String.valueOf(goAttempt))) {
            android.util.Log.i("NavVoice", "transit options ignored in state " + state);
            return;
        }
        int n = m.getInt(NavKeys.COUNT, 0);
        state = PICK_TRANSIT;
        misses = 0;
        items.clear();
        for (int i = 0; i < n; i++) items.add(m.get(NavKeys.optionLabel(i), "?"));
        items.add(GOOGLE_ITEM);
        sel = 0;
        shownAt = System.currentTimeMillis();
        String nt = m.get(NavKeys.NOTE, "");
        android.util.Log.i("NavVoice", "transit options: " + n + (nt.length() > 0 ? ", " + nt : ""));
        if (n == 0) {
            title = nt.length() > 0 ? nt : "Маршрутов транспортом нет";
            status = "нажмите: Google Карты на телефоне";
            changed();
            speaker.say("Маршрутов транспортом нет.", null);
            return;
        }
        title = nt.length() > 0 ? nt : "На чём ехать?";
        status = "";
        askAndListen(n == 1 ? items.get(0).split(" · ")[0] + ". Едем?" : "Вариантов " + n + ". Какой?");
    }

    private void chooseTransit(int i) {
        int n = items.size() - 1; // without Google Maps
        android.util.Log.i("NavVoice", "transit choice " + i + " of " + n);
        state = START;
        title = i < n ? items.get(i).split(" · ")[0] + ": готовлю…" : "Открываю Google Карты…";
        items.clear();
        status = "";
        changed();
        NavMessage tg = new NavMessage(NavMessage.TYPE_TRANSIT_GO).put(NavKeys.INDEX, i < n ? i : -1)
                .put(NavKeys.REQUEST, String.valueOf(goAttempt));
        if (!link.send(tg)) failed("Нет связи с телефоном");
        final int attempt = goAttempt;
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (state == START && attempt == goAttempt) {
                    failed("Телефон не ответил");
                    timedOut = true;
                }
            }
        }, 45000);
    }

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
        status = ""; // «телефон ищет адрес…» stayed under the list
        items.clear();
        for (String[] p : places) {
            int d = parse(p[4]);
            String city = p[1] == null || p[1].length() == 0 ? "" : " · " + p[1];
            items.add(p[0] + city + (d >= 0 ? " · " + Fmt.distance(d) : ""));
        }
        if (pickingFrom) {
            items.add(HERE);
            if (places.isEmpty()) items.add(typed ? TYPED_AGAIN : AGAIN);
        }
        sel = 0;
        shownAt = System.currentTimeMillis();
        String err = m.get(NavKeys.ERROR);
        android.util.Log.i("NavVoice", "places for «" + query + "»: " + places.size() + (err != null ? ", " + err : ""));
        if (places.isEmpty() && pickingFrom) {
            title = "Не нашёл, откуда: " + query;
            status = err != null ? err : typed ? "введите иначе на телефоне или выберите" : "скажите иначе или выберите";
            sel = items.size() - 1;
            changed();
            speaker.say(typed ? "Не нашёл, откуда." : "Не нашёл, откуда. Скажите иначе.", null);
            return;
        }
        if (places.isEmpty()) {
            // nothing to confirm: never preselect a route; OsmAnd's blind search only when offline
            title = "Не нашёл: " + query;
            if (err != null) items.add(OSMAND_ITEM);
            items.add(typed ? TYPED_AGAIN : AGAIN);
            sel = items.size() - 1;
            status = err != null ? err : typed ? "введите адрес иначе на телефоне" : "скажите адрес иначе";
            changed();
            speaker.say(typed ? "Не нашёл." : "Не нашёл. Скажите иначе.", null);
            return;
        }
        if (pickingFrom) {
            title = places.size() == 1 ? "Отсюда начать?" : "Откуда именно?";
            askAndListen(places.size() == 1 ? places.get(0)[0] + ". Отсюда?" : "Нашёл " + places.size() + ". Какое?");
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
        if ("share".equals(rq) && m.getBool(NavKeys.PREVIEW)) {
            // a route OsmAnd sent («Отправить на очки»): shown whatever the glasses were doing
            if (isOpen()) close();
            speaker.say("Маршрут из OsmAnd. Листайте по шагам", null);
            host.voicePreview(kz.rokid.navshared.Geo.fromE6(m.getInt(NavKeys.LAT, 0)), kz.rokid.navshared.Geo.fromE6(m.getInt(NavKeys.LON, 0)), m.get(NavKeys.TEXT, ""),
                    m.get(NavKeys.STAGES, ""), m.get(NavKeys.PREVIEW_WHY, ""));
            return;
        }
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
        if (m.getBool(NavKeys.OK) && m.getBool(NavKeys.PREVIEW)) {
            // far start: nothing is guided; the route shows as a still picture until a tap
            close();
            speaker.say("Просмотр. Листайте колесом или свайпом по шагам маршрута", null);
            host.voicePreview(kz.rokid.navshared.Geo.fromE6(m.getInt(NavKeys.LAT, 0)), kz.rokid.navshared.Geo.fromE6(m.getInt(NavKeys.LON, 0)), m.get(NavKeys.TEXT, ""),
                    m.get(NavKeys.STAGES, ""), m.get(NavKeys.PREVIEW_WHY, ""));
            return;
        }
        state = RESULT;
        items.clear();
        boolean ok = m.getBool(NavKeys.OK);
        if (ok && goMode != null) host.voiceSetMode(goMode);
        goMode = null;
        title = ok ? "Маршрут построен" : "Не получилось";
        status = m.get(NavKeys.TEXT, "");
        changed();
        speaker.say(ok ? "Маршрут построен" : "Не получилось", null);
        if (ok) {
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (state == RESULT && status.length() <= 40) close(); // a long text waits for a tap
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
        if (state == ASK_FROM || state == ASK_PLACE) {
            // a whole command can carry the mode («на машине до гостиницы ибис», «… на автобусе»):
            // the mode question is skipped later; the words win over a button pressed on the phone
            String[] ms = VoiceWords.splitMode(text);
            if (ms != null) {
                String pressed = typedProfile;
                typedProfile = VoiceWords.chooseProfile(pressed, ms[0]);
                android.util.Log.i("NavVoice", "mode in the phrase: " + ms[0] + (pressed != null ? " (pressed " + pressed + ")" : "")
                        + " → " + typedProfile + ", rest «" + ms[1] + "»");
                if (ms[1].length() == 0) {
                    // only the mode: from here (at «Откуда?») or ask again (at «Куда?»)
                    if (state == ASK_FROM) fromHere("mode only");
                    else retry("способ: " + modeName(typedProfile) + ". Куда?", "Куда?");
                    return;
                }
                text = ms[1];
            }
            if (text.trim().toLowerCase(java.util.Locale.ROOT).matches("(?:до|в|во|к|ко|на)")) {
                // «до» and nothing after it (the recognizer cut the phrase): ask where to
                if (state == ASK_FROM) fromHere("destination cut off");
                else retry("", "Куда?");
                return;
            }
            {
                // «до гостиницы ибис» alone: the destination, from here
                String to = VoiceWords.destinationOnly(text, ms != null);
                if (to != null) {
                    if (state == ASK_FROM) {
                        pendingTo = to;
                        fromHere("destination only");
                        return;
                    }
                    text = to;
                }
            }
        }
        if (state == ASK_FROM) {
            if (VoiceWords.isHere(text)) {
                fromHere("said");
                return;
            }
            String[] ft = kz.rokid.navshared.AddressWords.fromTo(text);
            if (ft != null) {
                // the whole trip in one phrase ("из X до Y"): confirm X like a spoken start,
                // then Y is searched around it without asking «Куда?»
                pendingTo = ft[1];
                text = ft[2].length() > 0 ? ft[0] + " " + ft[2] : ft[0];
                android.util.Log.i("NavVoice", "one phrase: from «" + text + "», to «" + pendingTo + "»");
            }
            {
                query = text;
                pickingFrom = true;
                state = SEARCH;
                title = "Ищу, откуда: " + text;
                status = "телефон ищет…";
                changed();
                if (!link.send(new NavMessage(NavMessage.TYPE_FIND).put(NavKeys.QUERY, text))) {
                    failed("Нет связи с телефоном");
                }
                return;
            }
        }
        if (state == ASK_PLACE) {
            query = text;
            state = SEARCH;
            title = "Ищу: " + text;
            status = "телефон ищет адрес…";
            changed();
            NavMessage f = new NavMessage(NavMessage.TYPE_FIND).put(NavKeys.QUERY, text);
            if (from != null) f.put(NavKeys.FROM_LAT, from[2]).put(NavKeys.FROM_LON, from[3]);
            if (!link.send(f)) {
                failed("Нет связи с телефоном");
            }
        } else if (state == PICK) {
            int c = VoiceWords.parseChoice(text, places.size());
            if (c == VoiceWords.CANCEL) {
                close();
            } else if (pickingFrom && VoiceWords.isHere(text)) {
                fromHere("said");
            } else if (c >= 0) {
                choosePlace(c);
            } else if ((c = byName(text)) >= 0) {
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
        } else if (state == PICK_TRANSIT) {
            int c = VoiceWords.parseChoice(text, items.size());
            if (c == VoiceWords.CANCEL) close();
            else if (c >= 0) chooseTransit(c);
            else if (text.toLowerCase(java.util.Locale.ROOT).contains("гугл")) chooseTransit(items.size() - 1);
            else retry("не понял: «" + text + "»", "Скажите номер варианта");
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
        if (state == ASK_FROM) {
            if (!voice.hadSpeech && sel == 0) {
                fromHere("silence");
            } else {
                // something was said but not understood: ask again, never take "here" silently
                sel = 1;
                if (++misses >= 2) {
                    status = message + " · нажмите: отсюда, или листайте";
                    sel = 0;
                    changed();
                } else {
                    status = message;
                    askAndListen("Не расслышал. Откуда?");
                }
            }
            return;
        }
        if (state == ASK_PLACE) {
            status = message + " · нажмите, чтобы повторить";
            changed();
        } else if (state == PICK || state == ASK_MODE || state == CONFIRM_FAR || state == PICK_TRANSIT) {
            retry(message, null);
        }
    }

    // ---- steps ----------------------------------------------------------------------------

    private void choosePlace(int i) {
        if (pickingFrom) {
            if (i >= places.size()) {
                fromHere("no start found");
                return;
            }
            from = places.get(i);
            android.util.Log.i("NavVoice", "from: " + from[0] + " " + from[2] + "," + from[3]);
            places.clear();
            askTo();
            return;
        }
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
                items.add(typed ? "Нет, закрыть" : "Нет, сказать заново");
                sel = 1; // the safe choice is preselected
                askAndListen((p[1].length() > 0 ? p[1] + ", " : "") + Fmt.distance(d) + ". Точно туда?");
                return;
            }
        }
        confirmedPlace();
    }

    private void confirmedPlace() {
        android.util.Log.i("NavVoice", "place confirmed: " + (places.isEmpty() ? "OsmAnd «" + query + "»" : places.get(0)[0]));
        if (typedProfile != null) {
            for (int k = 0; k < MODE_PROFILES.length; k++) {
                if (MODE_PROFILES[k].equals(typedProfile)) {
                    chooseMode(k);
                    return;
                }
            }
        }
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
        // the layout follows the mode only once the route is really guided: a preview (far
        // start) must not leave «НА МАШИНЕ» behind for his next route in OsmAnd
        goMode = i < 3 ? profile : null;
        NavMessage go = new NavMessage(NavMessage.TYPE_GO).put(NavKeys.PROFILE, profile);
        if (places.isEmpty()) {
            go.put(NavKeys.QUERY, query);
        } else {
            String[] p = places.get(0);
            go.put(NavKeys.NAME, p[0]).put(NavKeys.LAT, p[2]).put(NavKeys.LON, p[3]);
        }
        state = START;
        items.clear();
        final boolean transit = NavKeys.PROFILE_TRANSIT.equals(profile) && host.ownTransit() && !places.isEmpty();
        if (transit) go.put(NavKeys.OWN_TRANSIT, true);
        title = transit ? "Транспорт: ищу линии…" : MODE_ITEMS[i] + ": строю маршрут…";
        status = transit ? "в первый раз скачиваю линии района, до 2 минут" : "";
        changed();
        timedOut = false;
        final int attempt = ++goAttempt;
        go.put(NavKeys.REQUEST, String.valueOf(attempt));
        go.put(NavKeys.SHARED, host.sharedRoute());
        if (from != null) go.put(NavKeys.FROM_LAT, from[2]).put(NavKeys.FROM_LON, from[3]).put(NavKeys.FROM_NAME, from[0]);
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
        }, transit ? 180000 : 45000); // lines of a new area: one Overpass download, up to 150 s
    }

    private void failed(String why) {
        state = RESULT;
        items.clear();
        title = "Не получилось";
        status = why;
        changed();
    }

    /** Wrong or no answer: ask once more, then leave the choice to the ring. */
    private void retry(String why, String prompt) {
        status = why;
        if (++misses >= 2) {
            status = (why.isEmpty() ? "" : why + " · ") + "выберите листанием и нажатием";
            changed();
            return;
        }
        if (prompt != null) askAndListen(prompt);
        else listenNow();
    }

    private String shownTitle = "";

    /** Redraw; a new question or message starts at its top. */
    private void changed() {
        if (!title.equals(shownTitle)) {
            shownTitle = title;
            scroll = 0;
        }
        host.voiceChanged();
    }

    private void askAndListen(String prompt) {
        listening = false;
        lastPrompt = prompt;
        changed();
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
        if (typed) {
            // typed on the phone: the answer comes by swipe/ring and press, never the mic
            listening = false;
            if (state == ASK_PLACE || state == ASK_FROM) status = "выберите листанием и нажатием";
            changed();
            return;
        }
        listening = true;
        // only «Откуда» with "here" selected ends on short silence; other steps keep 6 s
        voice.noSpeechMs = state == ASK_FROM && sel == 0 ? FROM_SILENCE_MS : 6000;
        if (state == ASK_PLACE) status = "говорите…";
        changed();
        voice.listen(this);
    }

    private void stopAudio() {
        speaker.stop();
        voice.cancel();
        listening = false;
    }

    /** "международный" → the one offered place whose name has that word (stem); -1 if none or several. */
    private int byName(String text) {
        int hit = -1;
        for (String w : text.toLowerCase(java.util.Locale.ROOT).replace('ё', 'е').split("[^\\p{L}\\p{N}]+")) {
            if (w.length() < 4) continue;
            String stem = w.length() > 6 ? w.substring(0, w.length() - 2) : w.substring(0, Math.min(w.length(), 5));
            int found = -1, count = 0;
            for (int i = 0; i < places.size(); i++) {
                String name = (places.get(i)[0] + " " + places.get(i)[1]).toLowerCase(java.util.Locale.ROOT).replace('ё', 'е');
                if (name.contains(stem)) {
                    found = i;
                    count++;
                }
            }
            if (count == 1) {
                if (hit >= 0 && hit != found) return -1; // words point to different places
                hit = found;
            }
        }
        if (hit >= 0) android.util.Log.i("NavVoice", "chosen by name: «" + text + "» → " + places.get(hit)[0]);
        return hit;
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
