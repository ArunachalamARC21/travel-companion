package com.travelassistant.data

internal class MemoryCache(private val now: () -> Long = System::currentTimeMillis) : PlaceCache {
    private val entries = HashMap<String, PlaceCache.Entry>()

    override fun read(key: String): PlaceCache.Entry? = entries[key]

    override fun write(key: String, body: String) {
        entries[key] = PlaceCache.Entry(body, now())
    }
}
