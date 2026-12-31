package com.invoke.mobile.data.api

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the InvokeAI REST payload parsing used by the native screens.
 * Shapes follow the InvokeAI 7.0.2 API (gallery items, session queue, models list).
 */
class InvokeApiParsingTest {

    private val origin = "https://invoke.example.com"

    @Test
    fun `resolveMediaUrl makes root-relative media urls absolute`() {
        assertEquals(
            "https://invoke.example.com/api/v1/images/i/foo.png/full",
            InvokeApiParsing.resolveMediaUrl(origin, "api/v1/images/i/foo.png/full"),
        )
        assertEquals(
            "https://invoke.example.com/api/v1/images/i/foo.png/thumbnail",
            InvokeApiParsing.resolveMediaUrl(origin, "/api/v1/images/i/foo.png/thumbnail"),
        )
    }

    @Test
    fun `resolveMediaUrl passes absolute urls and base-pathed origins through`() {
        val baseWithSubPath = "https://invoke.example.com/invoke"
        assertEquals(
            "https://invoke.example.com/invoke/api/v1/images/i/x/full",
            InvokeApiParsing.resolveMediaUrl(baseWithSubPath, "api/v1/images/i/x/full"),
        )
        assertEquals(
            "https://cdn.example.com/video.mp4",
            InvokeApiParsing.resolveMediaUrl(origin, "https://cdn.example.com/video.mp4"),
        )
    }

    @Test
    fun `parseGalleryPage reads images and videos with resolved urls`() {
        val body = """
        {
          "limit": 50, "offset": 0, "total": 3,
          "items": [
            {
              "kind": "image", "name": "abc.png",
              "full_url": "api/v1/images/i/abc.png/full",
              "thumbnail_url": "api/v1/images/i/abc.png/thumbnail",
              "width": 1024, "height": 768,
              "starred": true, "is_intermediate": false,
              "created_at": "2026-01-02T03:04:05.000Z"
            },
            {
              "kind": "video", "name": "clip.mp4",
              "full_url": "api/v2/videos/i/clip.mp4/full",
              "thumbnail_url": "api/v2/videos/i/clip.mp4/thumbnail",
              "width": 512, "height": 512,
              "starred": false, "is_intermediate": false,
              "created_at": "2026-01-02T03:05:06.000Z",
              "duration": 4.5, "fps": 24
            }
          ]
        }
        """.trimIndent()

        val page = InvokeApiParsing.parseGalleryPage(body, origin, offset = 0)

        assertEquals(3, page.total)
        assertEquals(2, page.items.size)
        // 2 of 3 items loaded — the server has more.
        assertTrue(page.hasMore)

        val image = page.items[0]
        assertFalse(image.isVideo)
        assertEquals("abc.png", image.name)
        assertEquals("https://invoke.example.com/api/v1/images/i/abc.png/full", image.fullUrl)
        assertEquals("https://invoke.example.com/api/v1/images/i/abc.png/thumbnail", image.thumbnailUrl)
        assertTrue(image.starred)
        assertFalse(image.isIntermediate)
        assertNull(image.durationSeconds)

        val video = page.items[1]
        assertTrue(video.isVideo)
        assertEquals("clip.mp4", video.name)
        assertEquals(4.5, video.durationSeconds!!, 0.001)
    }

    @Test
    fun `parseGalleryPage computes hasMore and skips malformed entries`() {
        val items = JSONArray()
        repeat(50) { i ->
            items.put(JSONObject().put("kind", "image").put("name", "img-$i.png"))
        }
        items.put(JSONObject().put("kind", "image")) // no name — must be skipped
        val body = JSONObject()
            .put("limit", 50)
            .put("offset", 50)
            .put("total", 120)
            .put("items", items)
            .toString()

        val page = InvokeApiParsing.parseGalleryPage(body, origin, offset = 50)

        assertEquals(50, page.items.size)
        assertTrue(page.hasMore) // 50 + 50 < 120
    }

    @Test
    fun `parseQueueItems reads item ids and statuses`() {
        val body = """
        [
          {"item_id": 1, "status": "completed", "priority": 0, "batch_id": "b1"},
          {"item_id": 2, "status": "in_progress", "priority": 1, "batch_id": "b2"},
          {"item_id": 3, "status": "pending", "priority": 0, "batch_id": "b2"}
        ]
        """.trimIndent()

        val items = InvokeApiParsing.parseQueueItems(body)

        assertEquals(3, items.size)
        assertEquals(1L, items[0].itemId)
        assertEquals("completed", items[0].status)
        assertEquals(1, items[1].priority)
        assertEquals("pending", items[2].status)
    }

    @Test
    fun `parseQueueStatus reads the wrapped queue and processor objects`() {
        val body = """
        {
          "queue": {
            "queue_id": "default", "item_id": 7, "batch_id": "b1",
            "pending": 3, "in_progress": 1, "waiting": 0,
            "completed": 12, "failed": 2, "canceled": 1, "total": 19
          },
          "processor": {"queue_id": "default", "status": "paused", "started_session_id": null}
        }
        """.trimIndent()

        val status = InvokeApiParsing.parseQueueStatus(body)

        assertEquals(7L, status.currentItemId)
        assertEquals(3, status.pending)
        assertEquals(1, status.inProgress)
        assertEquals(12, status.completed)
        assertEquals(2, status.failed)
        assertEquals(19, status.total)
        assertTrue(status.processorPaused)
    }

    @Test
    fun `parseQueueStatus survives a flat shape and missing processor`() {
        val body = """
        {
          "queue_id": "default", "item_id": null,
          "pending": 0, "in_progress": 0, "waiting": 0,
          "completed": 5, "failed": 0, "canceled": 0, "total": 5
        }
        """.trimIndent()

        val status = InvokeApiParsing.parseQueueStatus(body)

        assertNull(status.currentItemId)
        assertEquals(5, status.completed)
        assertFalse(status.processorPaused)
    }

    @Test
    fun `parseModels reads the wrapped models list`() {
        val body = """
        {
          "models": [
            {"key": "main/sdxl/a", "name": "SDXL 1.0", "base": "sdxl", "type": "main", "format": "diffusers"},
            {"key": "vae/x/b", "name": "VAE-ft", "base": "sd-1", "type": "vae", "format": "checkpoint"}
          ]
        }
        """.trimIndent()

        val models = InvokeApiParsing.parseModels(body)

        assertEquals(2, models.size)
        assertEquals("SDXL 1.0", models[0].name)
        assertEquals("sdxl", models[0].base)
        assertEquals("main", models[0].type)
        assertEquals("diffusers", models[0].format)
        assertEquals("vae", models[1].type)
    }

    @Test
    fun `parseModels skips nameless records`() {
        val body = """
        {"models": [{"base": "sdxl"}, {"name": "Good Model", "type": "main"}]}
        """.trimIndent()

        val models = InvokeApiParsing.parseModels(body)

        assertEquals(1, models.size)
        assertEquals("Good Model", models[0].name)
    }

    @Test
    fun `parseBoards reads a bare BoardDTO array`() {
        val body = """
        [
          {"board_id": "b1", "board_name": "Portraits", "image_count": 12, "video_count": 2},
          {"board_id": "b2", "board_name": "Wallpapers", "image_count": 5}
        ]
        """.trimIndent()

        val boards = InvokeApiParsing.parseBoards(body)

        assertEquals(2, boards.size)
        assertEquals("b1", boards[0].boardId)
        assertEquals("Portraits", boards[0].name)
        assertEquals(12, boards[0].imageCount)
        assertEquals(2, boards[0].videoCount)
        assertEquals("Wallpapers", boards[1].name)
    }

    @Test
    fun `parseBoard reads a single board create response`() {
        val body = """{"board_id": "b9", "board_name": "Trip", "image_count": 0, "video_count": 0}"""

        val board = InvokeApiParsing.parseBoard(body)

        assertEquals("b9", board.boardId)
        assertEquals("Trip", board.name)
    }

    @Test
    fun `parseWorkflowName unwraps the stringified workflow JSON`() {
        val workflowJson = JSONObject().put("name", "My Upscale Flow").put("nodes", JSONObject()).toString()
        val body = JSONObject()
            .put("workflow", workflowJson)
            .put("graph", JSONObject.NULL)
            .toString()

        assertEquals("My Upscale Flow", InvokeApiParsing.parseWorkflowName(body))
    }

    @Test
    fun `parseWorkflowName returns null for absent blank or unparseable workflows`() {
        assertNull(InvokeApiParsing.parseWorkflowName("""{"workflow": null}"""))
        assertNull(InvokeApiParsing.parseWorkflowName("""{"workflow": ""}"""))
        assertNull(InvokeApiParsing.parseWorkflowName("""{"workflow": "not json"}"""))
        assertNull(InvokeApiParsing.parseWorkflowName("""{"workflow": "{}"}"""))
    }

    @Test
    fun `parseMetadataRows extracts the common generation fields`() {
        val metadata = """
        {
          "sd-4-denoise": {
            "model": {"name": "FLUX.1-dev", "base": "flux"},
            "positive_prompt": "a cat",
            "negative_prompt": "",
            "steps": 28,
            "cfg_scale": 3.5,
            "scheduler": "euler",
            "seed": 12345,
            "width": 1024,
            "height": 768
          }
        }
        """.trimIndent()

        val rows = InvokeApiParsing.parseMetadataRows(JSONObject(metadata))

        val byLabel = rows.toMap()
        assertEquals("FLUX.1-dev", byLabel["Model"])
        assertEquals("a cat", byLabel["Prompt"])
        assertEquals("28", byLabel["Steps"])
        assertEquals("3.5", byLabel["CFG scale"])
        assertEquals("euler", byLabel["Scheduler"])
        assertEquals("12345", byLabel["Seed"])
        assertEquals("1024", byLabel["Width"])
        assertEquals("768", byLabel["Height"])
        // Blank values are dropped.
        assertFalse(byLabel.containsKey("Negative prompt"))
    }
}
