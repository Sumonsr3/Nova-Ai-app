package com.novaai.app.control

import kotlinx.coroutines.flow.MutableStateFlow

/** টুল (ভয়েসে লোকেশন ইত্যাদি) অনুমতি না পেলে এখানে চাওয়া জানায়; Home পর্দা সিস্টেম ডায়ালগ দেখায়। */
object PermBus {
    val request = MutableStateFlow<List<String>>(emptyList())
    val LOCATION = listOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)
}
