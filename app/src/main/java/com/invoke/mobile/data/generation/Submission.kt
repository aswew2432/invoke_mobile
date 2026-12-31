package com.invoke.mobile.data.generation

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * The queue submission of InvokeAI 7.0.2, ported from
 * features/queue/core/promptBatch.ts + data/submissionApi.ts:
 * consecutive seeds zipped with the prompts, one run list, destination 'gallery',
 * caller-owned idempotency key, then the acknowledge call.
 */
object Submission {
    const val SEED_MAX = 4_294_967_295L // platform/core/seed.ts:6
    const val MAX_QUEUE_BATCH_ITEMS = 10_000 // promptBatch.ts:5

    /** generateSeedSequence (promptBatch.ts:23): consecutive seeds wrapping over 0..SEED_MAX. */
    fun seedSequence(start: Long, count: Int, step: Long = 1L): List<Long> {
        val range = SEED_MAX + 1
        val n = count.coerceIn(1, MAX_QUEUE_BATCH_ITEMS)
        return (0 until n).map { i ->
            (((start + i * step) % range) + range) % range
        }
    }

    /** resolveGenerateSeed (graph.ts:2650): random = floor(rand * SEED_MAX). */
    fun resolveSeed(s: GenSettings): Long =
        if (s.seedRandom) (Math.floor(Math.random() * SEED_MAX)).toLong() else s.seed

    /**
     * buildGeneratePromptBatchPlan (promptBatch.ts:266-313), single-prompt branch:
     * seed step 1 when randomizing (per-iteration), 0 when the seed is held.
     * data = [[seed datum, positive datum, negative datum]]; runs = iterations when held else 1.
     */
    fun buildBatchData(s: GenSettings, seed: Long): Pair<JSONArray, Int> {
        val iterations = s.imageCount.coerceIn(1, MAX_QUEUE_BATCH_ITEMS)
        val isHeld = !s.seedRandom
        val seeds = if (isHeld) listOf(seed) else seedSequence(seed, iterations, 1)
        val inner = JSONArray()
            .put(JSONObject().put("field_name", "value").put("node_path", "seed").put("items", JSONArray(seeds)))
            .put(
                JSONObject().put("field_name", "value").put("node_path", "positive_prompt")
                    .put("items", JSONArray(seeds.map { s.prompt }))
            )
            .put(
                JSONObject().put("field_name", "value").put("node_path", "negative_prompt")
                    .put("items", JSONArray(seeds.map { s.negativePrompt }))
            )
        // frontend shape: data[0] IS the run list [seedDatum, promptDatum, negDatum] (promptBatch.ts:290-293)
        val data = JSONArray().put(inner)
        return data to if (isHeld) iterations else 1
    }

    /** The enqueue body (submissionApi.ts:77-88): {batch: {data, destination, graph, idempotency_key, runs}}. */
    fun buildEnqueueBody(graph: JSONObject, s: GenSettings, idempotencyKey: String, seed: Long): JSONObject {
        val (data, runs) = buildBatchData(s, seed)
        return JSONObject().put(
            "batch",
            JSONObject()
                .put("data", data)
                .put("destination", "gallery")
                .put("graph", graph)
                .put("idempotency_key", idempotencyKey)
                .put("runs", runs)
        )
    }

    fun newIdempotencyKey(): String = "mobilev1:${UUID.randomUUID()}"

    /** parseEnqueueResult: EnqueueBatchResult (session_queue.py:535) → batch_id + item ids. */
    fun parseEnqueueResult(body: String): Triple<String, Int, List<Long>> {
        val root = JSONObject(body)
        val batchId = root.optJSONObject("batch")?.optString("batch_id").orEmpty()
        val enqueued = root.optInt("enqueued", 0)
        val itemIds = mutableListOf<Long>()
        val arr = root.optJSONArray("item_ids")
        if (arr != null) for (i in 0 until arr.length()) itemIds.add(arr.optLong(i))
        return Triple(batchId, enqueued, itemIds)
    }
}
