package com.example.data.memory

import com.example.data.local.MemoryDao
import com.example.data.security.KeystoreCryptoManager
import com.example.domain.model.MemoryCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class RetrievedMemory(
    val id: String,
    val category: MemoryCategory,
    val key: String,
    val value: String,
    val pinned: Boolean,
    val score: Int,
)

/**
 * Selects only the minimum relevant local memories for cloud Gemini context injection.
 * Never dumps the entire memory database to the cloud.
 */
@Singleton
class LocalMemoryRetriever @Inject constructor(
    private val memoryDao: MemoryDao,
    private val crypto: KeystoreCryptoManager,
) {
    suspend fun retrieveRelevantMemories(
        query: String,
        maxItems: Int = MAX_CONTEXT_MEMORIES,
        maxTotalChars: Int = MAX_CONTEXT_CHARS,
    ): List<RetrievedMemory> = withContext(Dispatchers.IO) {
        val allRows = memoryDao.getAllSnapshot()
        if (allRows.isEmpty()) return@withContext emptyList()

        val queryTokens = tokenize(query)
        val now = System.currentTimeMillis()

        val scored = allRows.mapNotNull { entity ->
            val decrypted = crypto.decryptResult(entity.encryptedValue).getOrNull().orEmpty().trim()
            if (decrypted.isEmpty()) return@mapNotNull null

            val category = runCatching { MemoryCategory.valueOf(entity.category) }
                .getOrDefault(MemoryCategory.CONTEXT)
            val entryTokens = tokenize("${entity.key} $decrypted ${category.displayName}")
            val overlap = queryTokens.count { it in entryTokens }

            val recencyBonus = when {
                (now - entity.updatedAtMs) < 86_400_000L * 3 -> 2
                (now - entity.updatedAtMs) < 86_400_000L * 14 -> 1
                else -> 0
            }
            val pinBonus = if (entity.pinned) 3 else 0
            val score = (overlap * 5) + pinBonus + recencyBonus

            // Strictly skip unrelated unpinned memories so private unrelated entries are not uploaded.
            if (overlap == 0 && !entity.pinned) return@mapNotNull null

            RetrievedMemory(
                id = entity.id,
                category = category,
                key = entity.key,
                value = decrypted,
                pinned = entity.pinned,
                score = score,
            )
        }.sortedWith(compareByDescending<RetrievedMemory> { it.score }.thenByDescending { it.pinned })

        val selected = mutableListOf<RetrievedMemory>()
        var charCount = 0
        for (item in scored) {
            if (selected.size >= maxItems) break
            val lineLen = item.category.displayName.length + item.key.length + item.value.length + 12
            if (selected.isNotEmpty() && charCount + lineLen > maxTotalChars) break
            selected.add(item)
            charCount += lineLen
        }
        selected
    }

    fun formatForSystemContext(items: List<RetrievedMemory>): String {
        if (items.isEmpty()) return ""
        return buildString {
            append("Relevant user memory (share minimally, use only if helpful):\n")
            items.forEach { m ->
                append("- [${m.category.displayName}] ${m.key}: ${m.value}\n")
            }
        }
    }

    private fun tokenize(text: String): Set<String> {
        return text.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .toSet()
    }

    companion object {
        const val MAX_CONTEXT_MEMORIES = 5
        const val MAX_CONTEXT_CHARS = 600

        private val STOP_WORDS = setOf(
            "the", "and", "for", "that", "this", "with", "from", "your", "have", "what",
            "when", "where", "how", "who", "why", "are", "was", "were", "can", "could",
            "would", "should", "will", "just", "hey", "jarvis", "please", "tell", "about",
        )
    }
}
