package com.invoke.mobile.data

import java.util.UUID

data class ServerProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val baseUrl: String,
    val isTailscale: Boolean = false,
    val lastCheckedAt: Long = 0L,
    val lastReachable: Boolean = false,
) {
    companion object {
        fun new(name: String, baseUrl: String, isTailscale: Boolean): ServerProfile =
            ServerProfile(name = name.trim(), baseUrl = baseUrl.trim().trimEnd('/') + "/", isTailscale = isTailscale)
    }
}
