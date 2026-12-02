package app.voice.net

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs
import platform.posix.sockaddr_in
import platform.posix.sockaddr_in6

@OptIn(ExperimentalForeignApi::class)
actual fun globalIpv6Addresses(): List<ByteArray> = memScoped {
    val list = alloc<CPointerVar<ifaddrs>>()
    if (getifaddrs(list.ptr) != 0) return@memScoped emptyList()
    val found = mutableListOf<ByteArray>()
    var current = list.value
    while (current != null) {
        val address = current.pointed.ifa_addr
        if (address != null && address.pointed.sa_family.toInt() == AF_INET6) {
            val in6 = address.reinterpret<sockaddr_in6>().pointed
            val bytes = ByteArray(16) { in6.sin6_addr.__u6_addr.__u6_addr8[it].toByte() }
            if (isGlobalIpv6(bytes) && found.none { it.contentEquals(bytes) }) found += bytes
        }
        current = current.pointed.ifa_next
    }
    freeifaddrs(list.value)
    found
}

@OptIn(ExperimentalForeignApi::class)
actual fun privateIpv4Addresses(): List<ByteArray> = memScoped {
    val list = alloc<CPointerVar<ifaddrs>>()
    if (getifaddrs(list.ptr) != 0) return@memScoped emptyList()
    val found = mutableListOf<ByteArray>()
    var current = list.value
    while (current != null) {
        val address = current.pointed.ifa_addr
        if (address != null && address.pointed.sa_family.toInt() == AF_INET) {
            // The address bytes are in network order in memory.
            val raw = address.reinterpret<sockaddr_in>().pointed.sin_addr.ptr.reinterpret<ByteVar>()
            val bytes = ByteArray(4) { raw[it] }
            if (isPrivateIpv4(bytes) && found.none { it.contentEquals(bytes) }) found += bytes
        }
        current = current.pointed.ifa_next
    }
    freeifaddrs(list.value)
    found
}
