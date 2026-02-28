package org.example.front.platform

import androidx.activity.ComponentActivity

internal object ActivityHolder {
    @Volatile
    var currentActivity: ComponentActivity? = null
}
