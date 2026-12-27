package com.pira.veloce

/**
 * Identity of one live connection for the exit lookup: the
 * selected profile plus when this connection reached ON. A
 * server/profile/chain/mode change reconnects, so it gets a new
 * [started] (and usually a new [nodeId]); switching tabs, opening
 * the server list and background/foreground keep the same key,
 * so they must never trigger a new lookup.
 */
data class ExitConnectionKey(val nodeId: String, val started: Long)

