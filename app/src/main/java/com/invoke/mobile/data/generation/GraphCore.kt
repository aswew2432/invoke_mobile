package com.invoke.mobile.data.generation

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong
import java.util.UUID

/** A node handle: the exact node id stored in the graph, plus the invocation type. */
class NodeRef(val id: String, val type: String)

/**
 * Builds an InvokeAI backend graph ({id, nodes, edges}) exactly like the web frontend's
 * graphBuilder.ts: addNode merges is_intermediate/use_cache defaults, addEdge writes
 * source/destination pairs, createId appends a unique suffix to a logical name.
 */
class GraphBuilder(
    graphId: String,
    private val idSuffix: () -> String = { UUID.randomUUID().toString() },
) {
    val nodes = JSONObject()
    val edges = JSONArray()
    val json = JSONObject().put("id", graphId).put("nodes", nodes).put("edges", edges)

    /**
     * Adds a node. [fixedId] mirrors the frontend's literal `id: 'name'` nodes (verbatim id);
     * otherwise the id is `name-<unique>` like createId(name).
     */
    fun node(name: String, type: String, fixedId: String? = null, fields: JSONObject.() -> Unit = {}): NodeRef {
        val id = fixedId ?: "$name-${idSuffix()}"
        val n = JSONObject()
            .put("id", id)
            .put("type", type)
            .put("is_intermediate", true)
            .put("use_cache", true)
        n.fields()
        nodes.put(id, n)
        return NodeRef(id, type)
    }

    fun edge(from: NodeRef, fromField: String, to: NodeRef, toField: String) {
        edges.put(
            JSONObject()
                .put("source", JSONObject().put("node_id", from.id).put("field", fromField))
                .put("destination", JSONObject().put("node_id", to.id).put("field", toField))
        )
    }

    fun findNodeByType(type: String): JSONObject? {
        val keys = nodes.keys()
        while (keys.hasNext()) {
            val n = nodes.optJSONObject(keys.next())
            if (n != null && n.optString("type") == type) return n
        }
        return null
    }
}

/** Skips null/absent values the way the frontend's conditional spreads omit undefined fields. */
fun JSONObject.f(key: String, value: Any?) {
    if (value != null && value !== JSONObject.NULL) put(key, value)
}

/** toModelIdentifier: {key, name, base, type} plus hash/submodel_type when the record carries them. */
fun modelIdentifier(record: JSONObject?): JSONObject {
    val id = JSONObject()
    if (record == null) return id
    id.put("key", record.optString("key"))
    id.put("name", record.optString("name"))
    id.put("base", record.optString("base"))
    id.put("type", record.optString("type"))
    if (record.has("hash") && !record.isNull("hash")) id.put("hash", record.optString("hash"))
    if (record.has("submodel_type") && !record.isNull("submodel_type")) {
        id.put("submodel_type", record.optString("submodel_type"))
    }
    return id
}

fun imageField(imageName: String): JSONObject = JSONObject().put("image_name", imageName)

/** Deterministic suffix generator for tests: every id gets the same short, ordered suffix. */
fun testIdSuffix(): () -> String {
    val counter = AtomicLong(0)
    return { "%03d".format(counter.incrementAndGet()) }
}
