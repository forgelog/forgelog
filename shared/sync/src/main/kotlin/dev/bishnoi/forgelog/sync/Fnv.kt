package dev.bishnoi.forgelog.sync

private const val FNV_OFFSET = -3750763034362895579L // 0xcbf29ce484222325
private const val FNV_PRIME = 0x100000001b3L

/** 64-bit FNV-1a of the UTF-8 bytes of [text], as 16 lowercase hex digits. */
fun fnv1a64Hex(text: String): String {
    var hash = FNV_OFFSET
    for (byte in text.encodeToByteArray()) {
        hash = (hash xor (byte.toLong() and 0xff)) * FNV_PRIME
    }
    return hash.toULong().toString(16).padStart(16, '0')
}
