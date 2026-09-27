package dev.droidtop.library.prefs

import android.content.Context
/**
 * A simple key-value store implementation for Pluvia preferences.
 * This provides a stable storage solution for Pluvia-specific
 * settings and configuration data using SharedPreferences.
 *
 * The preferences use a file named "PluviaPreferences.preferences_pb" in the
 * application's shared preferences directory.
 */
class PluviaPreferences private constructor(private val context: Context) {

    companion object {
        private const val PREFERENCES_FILE_NAME = "PluviaPreferences.preferences_pb"
        private const val PREFERENCES_KEY_PREFIX = "pluvia_"

        @Volatile
        private var INSTANCE: PluviaPreferences? = null

        /**
         * Get the singleton instance of PluviaPreferences.
         * This creates the preferences storage lazily on first access.
         *
         * @param context The application context
         * @return The PluviaPreferences singleton
         */
        fun getInstance(context: Context): PluviaPreferences {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: PluviaPreferences(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    /**
     * Get the SharedPreferences instance for this class.
     * This is a lazy property that creates the preferences on first access.
     * The file will be created if it doesn't exist, or accessed if it does.
     */
    private val sharedPreferences by lazy {
        context.getSharedPreferences(PREFERENCES_FILE_NAME, Context.MODE_PRIVATE)
    }

    /**
     * The datastore for accessing preferences.
     * This is a property that wraps the shared preferences for compatibility
     * with code that expects a .datastore property. This prevents the
     * "datastore ENOENT" error on first launch when the file doesn't exist yet.
     */
    val datastore: Any
        get() {
            // Return the sharedPreferences as the datastore to prevent errors
            // when code expects a .datastore property but the file doesn't exist
            return sharedPreferences
        }

    /**
     * Check if a key exists in preferences.
     */
    fun contains(key: String): Boolean {
        return sharedPreferences.contains(key)
    }

    /**
     * Get the value for a key of a specific type.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> getValue(key: String, defaultValue: T): T {
        return when (defaultValue) {
            is Boolean -> sharedPreferences.getBoolean(key, defaultValue)
            is Int -> sharedPreferences.getInt(key, defaultValue)
            is Long -> sharedPreferences.getLong(key, defaultValue)
            is Float -> sharedPreferences.getFloat(key, defaultValue)
            is String -> sharedPreferences.getString(key, defaultValue)
            else -> defaultValue
        } as T
    }

    /**
     * Set the value for a key of a specific type.
     */
    fun <T : Any> setValue(key: String, value: T?) {
        val editor = sharedPreferences.edit()
        if (value == null) {
            editor.remove(key)
        } else {
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is String -> editor.putString(key, value)
            }
        }
        editor.apply()
    }

    /**
     * Clear all Pluvia preferences.
     * This is primarily useful for migration or testing scenarios.
     */
    fun clear() {
        sharedPreferences.edit().clear().apply()
    }
}