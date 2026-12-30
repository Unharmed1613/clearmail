package eu.clearmail.app.mail

import java.net.Inet4Address
import java.net.InetAddress

/** False for this phone, the home network and everything else that is not a single server on the internet. */
internal fun onTheInternet(address: InetAddress): Boolean {
    if (address.isLoopbackAddress || address.isAnyLocalAddress || address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress) return false
    val b = address.address.map { it.toInt() and 0xFF }
    if (address is Inet4Address) {
        return when (b[0]) {
            0 -> false
            100 -> b[1] !in 64..127 // shared by the customers of a provider, also used by some VPNs
            192 -> b[1] != 0 || b[2] != 0
            198 -> b[1] !in 18..19
            else -> b[0] < 240
        }
    }
    // Unique local addresses.
    if (b[0] and 0xFE == 0xFC) return false
    // Forms that carry an IPv4 address: NAT64, 6to4, and the old ones that begin with zeros.
    val inside = when {
        b.subList(0, 12) == listOf(0, 0x64, 0xFF, 0x9B) + List(8) { 0 } -> 12
        b[0] == 0x20 && b[1] == 0x02 -> 2
        b.subList(0, 10).all { it == 0 } -> 12
        else -> return true
    }
    return onTheInternet(InetAddress.getByAddress(address.address.copyOfRange(inside, inside + 4)))
}
