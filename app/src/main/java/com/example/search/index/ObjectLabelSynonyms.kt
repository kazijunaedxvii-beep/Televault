package com.example.search.index

import java.util.Locale

data class DetectedObjectLabel(
    val text: String,
    val confidence: Float
)

/**
 * Pure Kotlin synonym expander and formatter for on-device ML Kit Image Labeling results.
 * Filters strictly at [MIN_CONFIDENCE] (0.70) and enriches matched labels with everyday
 * English and Bangla synonyms so queries like "puppy", "auto", or "বিড়াল" find matching photos.
 */
object ObjectLabelSynonyms {

    const val MIN_CONFIDENCE = 0.70f

    private val SYNONYM_MAP: Map<String, List<String>> = mapOf(
        "dog" to listOf("puppy", "canine", "hound", "pet", "pooch", "কুকুর"),
        "cat" to listOf("kitten", "kitty", "feline", "pet", "বিড়াল"),
        "bird" to listOf("avian", "fowl", "sparrow", "pigeon", "পাখি"),
        "fish" to listOf("aquatic", "seafood", "goldfish", "মাছ"),
        "horse" to listOf("pony", "stallion", "equine", "ঘোড়া"),
        "car" to listOf("auto", "automobile", "vehicle", "sedan", "suv", "গাড়ি"),
        "bus" to listOf("coach", "transit", "vehicle", "বাস"),
        "train" to listOf("rail", "locomotive", "railway", "metro", "ট্রেন"),
        "bicycle" to listOf("bike", "cycle", "cycling", "সাইকেল"),
        "motorcycle" to listOf("motorbike", "scooter", "bike", "মোটরসাইকেল"),
        "airplane" to listOf("plane", "aircraft", "jet", "flight", "বিমান"),
        "boat" to listOf("ship", "vessel", "ferry", "kayak", "নৌকা"),
        "food" to listOf("meal", "dish", "cuisine", "snack", "lunch", "dinner", "breakfast", "খাবার"),
        "fruit" to listOf("produce", "fresh", "apple", "mango", "banana", "ফল"),
        "vegetable" to listOf("veggie", "produce", "greens", "সবজি"),
        "cake" to listOf("dessert", "pastry", "birthday", "sweet", "কেক"),
        "coffee" to listOf("espresso", "latte", "cafe", "drink", "beverage", "কফি"),
        "tea" to listOf("chai", "drink", "beverage", "cup", "চা"),
        "flower" to listOf("blossom", "bloom", "petal", "flora", "rose", "ফুল"),
        "plant" to listOf("foliage", "leaf", "greenery", "flora", "garden", "গাছ"),
        "tree" to listOf("forest", "woods", "palm", "nature", "বৃক্ষ", "গাছ"),
        "sky" to listOf("cloud", "clouds", "weather", "horizon", "atmosphere", "আকাশ"),
        "sunset" to listOf("dusk", "sunrise", "evening", "dawn", "horizon", "সূর্যাস্ত"),
        "beach" to listOf("coast", "shore", "sand", "seaside", "ocean", "sea", "সমুদ্র"),
        "water" to listOf("river", "lake", "sea", "ocean", "pool", "পানি", "নদী"),
        "mountain" to listOf("hill", "peak", "alp", "ridge", "hiking", "পাহাড়"),
        "building" to listOf("architecture", "house", "office", "tower", "city", "ভবন", "বাড়ি"),
        "house" to listOf("home", "residence", "cottage", "building", "বাড়ি"),
        "room" to listOf("interior", "indoor", "bedroom", "living", "ঘর"),
        "furniture" to listOf("chair", "table", "sofa", "desk", "bed", "আসবাব"),
        "chair" to listOf("seat", "stool", "armchair", "চেয়ার"),
        "table" to listOf("desk", "dining", "counter", "টেবিল"),
        "person" to listOf("human", "people", "portrait", "man", "woman", "মানুষ"),
        "smile" to listOf("happy", "laugh", "portrait", "joy", "হাসি"),
        "selfie" to listOf("portrait", "person", "face", "সেলফি"),
        "phone" to listOf("mobile", "smartphone", "device", "cellphone", "ফোন"),
        "computer" to listOf("laptop", "pc", "desktop", "screen", "monitor", "কম্পিউটার"),
        "laptop" to listOf("notebook", "computer", "pc", "ল্যাপটপ"),
        "book" to listOf("novel", "textbook", "reading", "notebook", "library", "বই"),
        "paper" to listOf("document", "page", "sheet", "note", "কাগজ"),
        "shoe" to listOf("sneaker", "footwear", "boot", "sandal", "জুতা"),
        "clothing" to listOf("shirt", "dress", "apparel", "outfit", "fashion", "পোশাক"),
        "bag" to listOf("backpack", "purse", "handbag", "luggage", "ব্যাগ"),
        "watch" to listOf("clock", "timepiece", "wristwatch", "ঘড়ি"),
        "glasses" to listOf("eyewear", "sunglasses", "spectacles", "চশমা"),
        "screenshot" to listOf("screen", "capture", "ui", "app", "স্ক্রিনশট"),
        "text" to listOf("writing", "document", "letter", "words", "লেখা"),
        "night" to listOf("evening", "dark", "moon", "citylight", "রাত"),
        "rain" to listOf("storm", "umbrella", "wet", "weather", "বৃষ্টি"),
        "sport" to listOf("game", "ball", "football", "cricket", "fitness", "খেলা"),
        "ball" to listOf("soccer", "football", "cricket", "sport", "বল"),
        "music" to listOf("instrument", "guitar", "concert", "song", "গান"),
        "wedding" to listOf("bride", "groom", "ceremony", "marriage", "বিয়ে"),
        "baby" to listOf("infant", "toddler", "child", "kid", "শিশু"),
        "road" to listOf("street", "highway", "lane", "path", "রাস্তা"),
        "bridge" to listOf("overpass", "viaduct", "সেতু")
    )

    /**
     * Filters ML Kit labels strictly at [minConfidence] (default 0.70), deduplicates
     * case-insensitively keeping highest confidence, and sorts descending.
     */
    fun filterConfidentLabels(
        rawLabels: List<DetectedObjectLabel>,
        minConfidence: Float = MIN_CONFIDENCE
    ): List<DetectedObjectLabel> {
        val bestByName = LinkedHashMap<String, DetectedObjectLabel>()
        for (item in rawLabels) {
            val clean = item.text.trim()
            if (clean.isEmpty() || item.confidence < minConfidence) continue
            val key = clean.lowercase(Locale.ROOT)
            val prev = bestByName[key]
            if (prev == null || item.confidence > prev.confidence) {
                bestByName[key] = DetectedObjectLabel(clean, item.confidence)
            }
        }
        return bestByName.values.sortedByDescending { it.confidence }
    }

    /**
     * Returns all synonyms for a single detected label (lowercased, deduplicated).
     */
    fun synonymsForLabel(label: String): List<String> {
        val key = label.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return emptyList()
        val exact = SYNONYM_MAP[key]
        if (exact != null) return exact
        // Match multi-word ML Kit labels like "Sports car" or "Domestic cat"
        val hits = LinkedHashSet<String>()
        for (token in key.split(Regex("\\s+"))) {
            SYNONYM_MAP[token]?.let { hits.addAll(it) }
        }
        return hits.toList()
    }

    /**
     * Builds the searchable FTS4 document string containing primary labels + confidence
     * followed by expanded synonyms so snippets stay readable while synonym queries match.
     */
    fun buildIndexedLabelText(confidentLabels: List<DetectedObjectLabel>): String {
        if (confidentLabels.isEmpty()) return ""
        val primarySummary = confidentLabels.joinToString(", ") { label ->
            val pct = (label.confidence * 100f).toInt().coerceIn(0, 100)
            "${label.text} ($pct%)"
        }
        val primaryKeys = confidentLabels.mapTo(HashSet()) { it.text.trim().lowercase(Locale.ROOT) }
        val expanded = LinkedHashSet<String>()
        for (label in confidentLabels) {
            for (syn in synonymsForLabel(label.text)) {
                if (syn.lowercase(Locale.ROOT) !in primaryKeys) {
                    expanded.add(syn)
                }
            }
        }
        return if (expanded.isEmpty()) {
            primarySummary
        } else {
            "$primarySummary — ${expanded.joinToString(", ")}"
        }
    }

    /**
     * Expands a raw query with synonym terms where applicable so either direction works.
     */
    fun expandQuerySynonyms(rawQuery: String): List<String> {
        val baseTerms = SearchTextUtils.extractQueryTerms(rawQuery)
        if (baseTerms.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        for (term in baseTerms) {
            val lower = term.lowercase(Locale.ROOT)
            out.add(term)
            SYNONYM_MAP[lower]?.let { out.addAll(it) }
            // Reverse lookup: e.g. "puppy" -> also match "dog"
            for ((canonical, syns) in SYNONYM_MAP) {
                if (syns.any { it.equals(lower, ignoreCase = true) }) {
                    out.add(canonical)
                }
            }
        }
        return out.toList()
    }
}
