package com.pira.veloce

import java.net.InetAddress
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnRoutingTest {
    private val v4Address = prefix("172.19.0.1", 30)
    private val v6Address = prefix("fd00::1", 126)
    private val v4Default = prefix("0.0.0.0", 0)
    private val v6Default = prefix("::", 0)

    @Test
    fun interfaceWithMissingDeviceRoutesIsNotReady() {
        val addresses = setOf(v4Address, v6Address)
        val routing = VpnRouting(addresses, setOf(v4Default, v6Default), emptyMap())

        assertFalse(routing.matches(addresses, emptySet()))
        assertFalse(routing.matches(addresses, setOf(v4Default)))
        assertTrue(routing.matches(addresses, setOf(v4Default, v6Default)))
    }

    @Test
    fun aRouteOnAnotherInterfaceWithTheSameSubnetDoesNotMatch() {
        val routing = VpnRouting(setOf(v4Address), setOf(v4Default), emptyMap())

        assertFalse(routing.matches(setOf(prefix("172.19.0.2", 30)), setOf(v4Default)))
    }

    @Test
    fun splitRoutingDoesNotRequireADefaultRouteOrAnotherAddressFamily() {
        val splitRoute = prefix("192.0.2.0", 24)
        val connectedRoute = prefix("172.19.0.0", 30)
        val routing = VpnRouting(setOf(v4Address), setOf(splitRoute), emptyMap())

        assertTrue(routing.matches(setOf(v4Address), setOf(splitRoute, connectedRoute)))
        assertFalse(routing.matches(setOf(v4Address), setOf(connectedRoute)))
    }

    private fun prefix(address: String, length: Int): VpnPrefix =
        VpnPrefix(InetAddress.getByName(address), length)
}
