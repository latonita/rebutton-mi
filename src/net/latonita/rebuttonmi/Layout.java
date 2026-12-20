package net.latonita.rebuttonmi;

import android.content.Context;

/**
 * A keyboard-layout overlay shipped in res/raw (see res/xml/keyboard_layouts.xml).
 * Each base variant maps known remote scancodes onto the six launch-key slots and names the
 * remote button behind each slot, so the UI can say "Netflix button" instead of "slot 1".
 *
 * Every base variant has a "media twin": identical, except that the Mi/PatchWall button
 * (scancodes 150, 580) becomes a real MEDIA_PLAY_PAUSE key for the foreground player.
 * The UI always works with the base variant; the twin is applied instead when the user
 * chooses Play/Pause for the PatchWall button.
 */
final class Layout {
    /** Name in keyboard_layouts.xml; also the last part of the layout descriptor. */
    final String id;
    final int nameRes;
    final int descRes;
    /** Button label per slot index; 0 when the variant leaves that slot unused. */
    final int[] buttonRes;
    /** Slot the PatchWall button uses in the base variant, or null if it has none. */
    final Slot patchSlot;
    /** Media twin (for a base variant) or null (for a twin). */
    Layout twin;
    /** Base variant (for a twin) or this. */
    Layout base = this;

    private Layout(String id, int nameRes, int descRes, int[] buttonRes, Slot patchSlot) {
        this.id = id;
        this.nameRes = nameRes;
        this.descRes = descRes;
        this.buttonRes = buttonRes;
        this.patchSlot = patchSlot;
    }

    static final String GLOBAL = "xiaomi_global";
    static final String RUSSIA = "xiaomi_russia";
    private static final String MEDIA_SUFFIX = "_media";

    /** Base variants, as offered by the wizard. */
    static final Layout[] VARIANTS = {
        new Layout(GLOBAL, R.string.layout_global, R.string.layout_global_desc,
            new int[]{R.string.btn_netflix, R.string.btn_prime, R.string.btn_mi,
                R.string.btn_youtube, R.string.btn_live, R.string.btn_hotstar},
            Slot.ALL[2]),
        new Layout(RUSSIA, R.string.layout_russia, R.string.layout_russia_desc,
            new int[]{R.string.btn_netflix, R.string.btn_prime, R.string.btn_ivi,
                R.string.btn_okko, R.string.btn_kinopoisk, R.string.btn_rutube},
            null),
    };

    /** Base variants and their media twins: every layout Rebutton publishes. */
    static final Layout[] ALL;

    static {
        int[] twinNames = {R.string.layout_global_media, R.string.layout_russia_media};
        ALL = new Layout[VARIANTS.length * 2];
        for (int i = 0; i < VARIANTS.length; i++) {
            Layout b = VARIANTS[i];
            int[] res = b.buttonRes.clone();
            if (b.patchSlot != null) res[b.patchSlot.index] = 0;
            Layout t = new Layout(b.id + MEDIA_SUFFIX, twinNames[i], b.descRes, res, null);
            t.base = b;
            b.twin = t;
            ALL[2 * i] = b;
            ALL[2 * i + 1] = t;
        }
    }

    boolean isTwin() {
        return base != this;
    }

    static Layout byId(String id) {
        if (id == null) return null;
        for (Layout l : ALL) if (l.id.equals(id)) return l;
        return null;
    }

    static Layout byDescriptor(Context c, String descriptor) {
        if (descriptor == null) return null;
        for (Layout l : ALL) if (l.descriptor(c).equals(descriptor)) return l;
        return null;
    }

    boolean uses(Slot s) {
        return buttonRes[s.index] != 0;
    }

    String buttonLabel(Context c, Slot s) {
        int r = buttonRes[s.index];
        return r == 0 ? c.getString(R.string.slot_generic, s.index + 1) : c.getString(r);
    }

    /** {@code <package>/<receiver class>/<layout name>}, as InputManager stores it. */
    String descriptor(Context c) {
        return c.getPackageName() + "/" + KeyboardLayoutsReceiver.class.getName() + "/" + id;
    }

    /**
     * Pre-selection for the wizard: always global. Neither the remote type (Settings.Global
     * hw_rc_type, ARM2 for both the global and the Russian XMRM-M2) nor the locale tells the
     * remotes apart: a global remote is often used with a Russian locale. The wizard offers
     * Russia as an explicit choice described by its buttons (ivi / Okko / Kinopoisk).
     */
    static Layout guess(Context c) {
        return byId(GLOBAL);
    }

    static String remoteType(Context c) {
        try {
            return android.provider.Settings.Global.getString(c.getContentResolver(), "hw_rc_type");
        } catch (RuntimeException e) {
            return null;
        }
    }
}
