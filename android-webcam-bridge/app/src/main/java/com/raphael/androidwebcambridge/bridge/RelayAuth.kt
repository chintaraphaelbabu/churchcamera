package com.raphael.androidwebcambridge.bridge

internal fun normalizeRelayToken(token: String?): String? =
    token?.trim()?.takeIf { it.isNotEmpty() && it.none { character -> character == '\r' || character == '\n' } }

internal fun relayAuthorizationHeader(token: String?): String? =
    normalizeRelayToken(token)?.let { "Bearer $it" }
