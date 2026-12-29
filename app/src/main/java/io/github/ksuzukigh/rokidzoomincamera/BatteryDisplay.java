package io.github.ksuzukigh.rokidzoomincamera;

final class BatteryDisplay {
    private BatteryDisplay() {}

    static int percentage(int level, int scale) {
        if (level < 0 || scale <= 0) return -1;
        return Math.max(0, Math.min(100, Math.round(level * 100f / scale)));
    }

    static String label(int percent, boolean charging) {
        if (percent < 0) return Lang.t("Бат. --%", "Bat. --%");
        if (charging) return Lang.t("Заряд ", percent >= 100 ? "Charged " : "Charging ") + percent + "%";
        if (percent <= 10) return Lang.t("Зарядите ", "Recharge ") + percent + "%";
        if (percent <= 20) return Lang.t("Мало ", "Low ") + percent + "%";
        return Lang.t("Бат. ", "Bat. ") + percent + "%";
    }
}
