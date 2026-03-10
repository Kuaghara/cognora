package org.example.front.platform

actual object UserAvatarStore {
    private const val PREF_NAME = "edu_user_avatars"
    private const val KEY_PREFIX = "avatar_"

    actual fun load(userId: Long): String? {
        val context = ActivityHolder.currentActivity?.applicationContext ?: return null
        val key = KEY_PREFIX + userId
        return context.getSharedPreferences(PREF_NAME, 0).getString(key, null)
    }

    actual fun save(userId: Long, base64Image: String) {
        val context = ActivityHolder.currentActivity?.applicationContext ?: return
        val key = KEY_PREFIX + userId
        context.getSharedPreferences(PREF_NAME, 0)
            .edit()
            .putString(key, base64Image)
            .apply()
    }

    actual fun clear(userId: Long) {
        val context = ActivityHolder.currentActivity?.applicationContext ?: return
        val key = KEY_PREFIX + userId
        context.getSharedPreferences(PREF_NAME, 0)
            .edit()
            .remove(key)
            .apply()
    }
}

