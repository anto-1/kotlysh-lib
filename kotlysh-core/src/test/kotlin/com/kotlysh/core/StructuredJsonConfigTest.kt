package com.kotlysh.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.element
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.encoding.encodeStructure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Timeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@Timeout(60)
class StructuredJsonConfigTest {
    private val lenient = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `session Json applies to eval, evaluate, read, store, and scoped value in py and node`(): Unit = runBlocking {
        // Default Json rejects unknown keys.
        py {
            assertFailsWith<RuntimeDecodeException> {
                eval<ConfiguredRecord>("{'name': 'ada', 'extra': 1}")
            }
        }

        py(json = lenient) {
            val fromEval = eval<ConfiguredRecord>("{'name': 'ada', 'extra': 1}")
            assertEquals(ConfiguredRecord("ada", "default"), fromEval)

            val fromEvaluate = evaluate<ConfiguredRecord>("{'name': 'grace', 'ignored': [1, 2]}")
            assertEquals(ConfiguredRecord("grace", "default"), fromEvaluate.value)
            assertTrue(fromEvaluate.execution.ok)

            // Per-call override wins over session Json.
            assertFailsWith<RuntimeDecodeException> {
                eval<ConfiguredRecord>("{'name': 'ada', 'extra': 1}", json = Json)
            }

            // Scoped value(...) and store(...) inherit encodeDefaults = true.
            val encodedViaValue = eval<JsonObject>("item", "item" to value(ConfiguredRecord("linus")))
            assertTrue("tag" in encodedViaValue, "Expected default field to be encoded: $encodedViaValue")

            val withoutDefault = eval<JsonObject>("item", "item" to value(ConfiguredRecord("linus"), json = Json))
            assertFalse("tag" in withoutDefault, "Per-call Json override should omit defaults: $withoutDefault")

            store(ConfiguredRecord("barbara")) { ref ->
                val raw = readJson(ref) as JsonObject
                assertTrue("tag" in raw, "store(...) should inherit session Json: $raw")
            }

            hold("{'name': 'ken', 'extra': True}") { ref ->
                assertEquals(ConfiguredRecord("ken", "default"), read<ConfiguredRecord>(ref))
            }
        }

        node(json = lenient) {
            val record = eval<ConfiguredRecord>("({ name: 'alan', extra: 99 })")
            assertEquals(ConfiguredRecord("alan", "default"), record)

            val encoded = eval<JsonObject>("item", "item" to value(ConfiguredRecord("donald")))
            assertTrue("tag" in encoded)

            hold("({ name: 'leslie', extra: 'skip' })") { ref ->
                assertEquals(ConfiguredRecord("leslie", "default"), read<ConfiguredRecord>(ref))
            }
        }
    }

    @Test
    fun `launchPy, launchNode, and top-level value accept custom Json`(): Unit = runBlocking {
        val outer = value(ConfiguredRecord("outer"), json = lenient)
        val pyResult = CompletableDeferred<Pair<ConfiguredRecord, Boolean>>()
        val nodeResult = CompletableDeferred<ConfiguredRecord>()

        launchPy(json = lenient) {
            val decoded = eval<ConfiguredRecord>("{'name': 'py', 'extra': 1}")
            val hasTag = eval<Boolean>("'tag' in item", "item" to outer)
            pyResult.complete(decoded to hasTag)
        }.join()
        launchNode(json = lenient) {
            nodeResult.complete(eval<ConfiguredRecord>("({ name: 'node', extra: 2 })"))
        }.join()

        assertEquals(ConfiguredRecord("py", "default") to true, pyResult.await())
        assertEquals(ConfiguredRecord("node", "default"), nodeResult.await())
    }
}

@Serializable(with = ConfiguredRecordSerializer::class)
internal data class ConfiguredRecord(val name: String, val tag: String = "default") {
    companion object {
        fun serializer(): KSerializer<ConfiguredRecord> = ConfiguredRecordSerializer
    }
}

internal object ConfiguredRecordSerializer : KSerializer<ConfiguredRecord> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("ConfiguredRecord") {
        element<String>("name")
        element<String>("tag", isOptional = true)
    }

    @OptIn(ExperimentalSerializationApi::class)
    override fun serialize(encoder: Encoder, value: ConfiguredRecord) {
        encoder.encodeStructure(descriptor) {
            encodeStringElement(descriptor, 0, value.name)
            if (shouldEncodeElementDefault(descriptor, 1) || value.tag != "default") {
                encodeStringElement(descriptor, 1, value.tag)
            }
        }
    }

    override fun deserialize(decoder: Decoder): ConfiguredRecord {
        var name: String? = null
        var tag = "default"
        decoder.decodeStructure(descriptor) {
            while (true) {
                when (val index = decodeElementIndex(descriptor)) {
                    0 -> name = decodeStringElement(descriptor, 0)
                    1 -> tag = decodeStringElement(descriptor, 1)
                    CompositeDecoder.DECODE_DONE -> break
                    else -> error("Unexpected index: $index")
                }
            }
        }
        return ConfiguredRecord(requireNotNull(name) { "Missing name" }, tag)
    }
}
