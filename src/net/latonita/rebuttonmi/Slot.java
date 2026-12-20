package net.latonita.rebuttonmi;

import android.content.Intent;

/**
 * One of the six Android app-launch keys that AOSP's PhoneWindowManager turns into
 * {@code Intent.makeMainSelectorActivity(MAIN, category)}. A layout variant maps remote
 * buttons (scancodes) onto these keys; LaunchKeyActivity receives the category.
 */
final class Slot {
    final int index;
    /** Key code name as written in the .kcm overlay. */
    final String keyName;
    /** Intent category the system starts for this key. */
    final String category;

    private Slot(int index, String keyName, String category) {
        this.index = index;
        this.keyName = keyName;
        this.category = category;
    }

    static final Slot[] ALL = {
        new Slot(0, "CALCULATOR", Intent.CATEGORY_APP_CALCULATOR),
        new Slot(1, "CALENDAR", Intent.CATEGORY_APP_CALENDAR),
        new Slot(2, "CONTACTS", Intent.CATEGORY_APP_CONTACTS),
        new Slot(3, "ENVELOPE", Intent.CATEGORY_APP_EMAIL),
        new Slot(4, "MUSIC", Intent.CATEGORY_APP_MUSIC),
        new Slot(5, "EXPLORER", Intent.CATEGORY_APP_BROWSER),
    };

    static Slot forCategory(String category) {
        if (category == null) return null;
        for (Slot s : ALL) if (s.category.equals(category)) return s;
        return null;
    }

    /** The slot an incoming launch-key intent is for (category on the intent or its selector). */
    static Slot fromIntent(Intent in) {
        if (in == null) return null;
        Intent sel = in.getSelector();
        for (Slot s : ALL) {
            if (sel != null && sel.hasCategory(s.category)) return s;
            if (in.hasCategory(s.category)) return s;
        }
        return null;
    }
}
