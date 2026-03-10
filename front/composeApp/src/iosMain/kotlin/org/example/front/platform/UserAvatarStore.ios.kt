package org.example.front.platform

import platform.Foundation.NSUserDefaults

actual object UserAvatarStore {
    private const val KEY_PREFIX = "edu_user_avatar_"

    actual fun load(userId: Long): String? {
        val key = KEY_PREFIX + userId
        return NSUserDefaults.standardUserDefaults.stringForKey(key)
    }

    actual fun save(userId: Long, base64Image: String) {
        val key = KEY_PREFIX + userId
        NSUserDefaults.standardUserDefaults.setObject(base64Image, forKey = key)
    }

    actual fun clear(userId: Long) {
        val key = KEY_PREFIX + userId
        NSUserDefaults.standardUserDefaults.removeObjectForKey(key)
    }
}

