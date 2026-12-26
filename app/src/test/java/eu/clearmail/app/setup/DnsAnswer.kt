package eu.clearmail.app.setup

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/** Builds what a DNS server answers. The names of the answers point back to the question, as real servers do it. */
fun dnsAnswer(question: String, type: Int, vararg records: DnsRecord): ByteArray {
    val bytes = ByteArrayOutputStream()
    val out = DataOutputStream(bytes)
    fun name(value: String) {
        value.split('.').filter(String::isNotEmpty).forEach { out.writeByte(it.length); out.writeBytes(it) }
        out.writeByte(0)
    }
    listOf(0, 0x8180, 1, records.size, 0, 0).forEach(out::writeShort)
    name(question); out.writeShort(type); out.writeShort(1)
    for (record in records) {
        out.writeShort(0xC00C); out.writeShort(type); out.writeShort(1); out.writeInt(300)
        out.writeShort(record.host.length + (if (record.host.isEmpty()) 1 else 2) + if (type == DNS_SRV) 6 else 2)
        out.writeShort(record.priority)
        if (type == DNS_SRV) { out.writeShort(record.weight); out.writeShort(record.port) }
        name(record.host)
    }
    return bytes.toByteArray()
}
