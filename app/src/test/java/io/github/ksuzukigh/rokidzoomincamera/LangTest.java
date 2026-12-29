package io.github.ksuzukigh.rokidzoomincamera;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import java.util.Arrays;

import org.junit.After;
import org.junit.Test;

public final class LangTest {
    @After public void backToRussian() {
        Lang.english = false;
    }

    private static boolean cyrillic(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.UnicodeBlock.of(s.charAt(i)) == Character.UnicodeBlock.CYRILLIC) return true;
        }
        return false;
    }

    @Test public void russianIsTheDefault() {
        assertFalse(Lang.english);
        assertEquals("Язык / Language: русский", Lang.menuLabel());
    }

    @Test public void englishLabels() {
        Lang.english = true;
        assertEquals("● REC 02:05", RecordingDisplay.label(125L));
        assertEquals("9.1 MP", MediaLabels.megapixels(4032, 2268));
        assertEquals("3 MP", MediaLabels.megapixels(2000, 1500));
        assertEquals("2.4 MB", MediaLabels.fileSize((long) (2.4 * 1024 * 1024)));
        assertEquals("Low 20%", BatteryDisplay.label(20, false));
        assertEquals("Charging 99%", BatteryDisplay.label(99, true));
        assertEquals("Charged 100%", BatteryDisplay.label(100, true));
    }

    @Test public void noRussianLeftInEnglishSettings() {
        Lang.english = true;
        CaptureOptions o = new CaptureOptions();
        o.setAvailable(Arrays.asList(new int[]{1920, 1080}), Arrays.asList(30));
        for (int item = 0; item < CaptureOptions.ITEM_COUNT; item++) {
            assertFalse(cyrillic(o.itemName(item)));
            for (int i = 0; i < 12; i++) {
                assertFalse(o.valueLabel(item), cyrillic(o.valueLabel(item)));
                o.change(item, i < 9 ? 1 : -1);
            }
        }
        assertFalse(cyrillic(MainActivity.HELP_EN));
    }
}
