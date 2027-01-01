package kim.jaehwan.extension.music.network;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

/**
 * Runtime toggle controller for the reverse tethering offline check bypass.
 *
 * Reads the persisted SwitchPreference from Morphe's shared preferences file ("morphe_prefs")
 * without depending on app.morphe.extension.shared.* classes, avoiding duplicate-class conflicts
 * when applied alongside official Morphe Patches and allowing safe standalone operation.
 */
@SuppressWarnings("unused")
public final class BypassOfflineCheckPatch {
    private static final String PREFS_NAME = "morphe_prefs";
    private static final String PREF_KEY = "kim_jaehwan_bypass_offline_check";

    private static volatile boolean bypassEnabled = true;
    private static volatile boolean initialized = false;
    private static final Object LOCK = new Object();

    // SharedPreferences holds listeners in a WeakHashMap; retain a strong reference.
    private static SharedPreferences.OnSharedPreferenceChangeListener preferenceListener;

    private BypassOfflineCheckPatch() {
    }

    /**
     * Injection point called at the start of Application.onCreate().
     */
    public static void initialize(@Nullable Context context) {
        if (context == null || initialized) {
            return;
        }
        synchronized (LOCK) {
            if (initialized) {
                return;
            }
            Context appContext = context.getApplicationContext();
            if (appContext == null) {
                appContext = context;
            }
            SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            bypassEnabled = readEnabled(prefs);
            preferenceListener = (sharedPreferences, key) -> {
                if (key == null || PREF_KEY.equals(key)) {
                    bypassEnabled = readEnabled(sharedPreferences);
                }
            };
            prefs.registerOnSharedPreferenceChangeListener(preferenceListener);
            initialized = true;
        }
    }

    /**
     * Injection point checked by patched NetworkStatus methods.
     *
     * @return true when the offline check bypass is enabled (defaults to true).
     */
    public static boolean isBypassEnabled() {
        return bypassEnabled;
    }

    private static boolean readEnabled(SharedPreferences prefs) {
        try {
            return prefs.getBoolean(PREF_KEY, true);
        } catch (ClassCastException ignored) {
            return true;
        }
    }
}
