package app.voice.net

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface

actual fun privateIpv4Addresses(): List<ByteArray> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback && !it.isVirtual }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .map { it.address }
        .filter(::isPrivateIpv4)
}.getOrDefault(emptyList())

actual fun globalIpv6Addresses(): List<ByteArray> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback && !it.isVirtual }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet6Address>()
        .map { it.address }
        .filter(::isGlobalIpv6)
}.getOrDefault(emptyList())
