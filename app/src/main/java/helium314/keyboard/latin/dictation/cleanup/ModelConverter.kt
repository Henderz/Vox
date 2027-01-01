// SPDX-License-Identifier: GPL-3.0-only AND MIT
// The conversion is that of src/dictation/cleanup/v2/onnx/model.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Writes the weights of an ONNX model as normal numbers, so their inputs don't get rounded to 8 bits when using the model.
 * This would make it miss a lot, because a few large values leave no precision for the others. Hex does the same, but each
 * time the model is loaded.
 *
 * Replaces DynamicQuantizeLinear -> MatMulInteger -> Cast -> Mul with MatMul, and copies everything else. Only understands as
 * much of the format (protocol buffers) as necessary.
 */
internal object ModelConverter {
    // field numbers in https://github.com/onnx/onnx/blob/main/onnx/onnx.proto
    private const val MODEL_GRAPH = 7
    private const val GRAPH_NODE = 1
    private const val GRAPH_INITIALIZER = 5
    private const val GRAPH_OUTPUT = 12
    private const val OUTPUT_NAME = 1
    private const val NODE_INPUT = 1
    private const val NODE_OUTPUT = 2
    private const val NODE_TYPE = 4
    private const val TENSOR_DIMENSIONS = 1
    private const val TENSOR_TYPE = 2
    private const val TENSOR_FLOATS = 4
    private const val TENSOR_INTEGERS = 5
    private const val TENSOR_NAME = 8
    private const val TENSOR_DATA = 9
    private const val TENSOR_EXTERNAL_DATA = 13
    private const val TENSOR_DATA_LOCATION = 14
    private const val EXTERNAL = 1
    private const val TYPE_FLOAT = 1
    private const val TYPE_UINT8 = 2
    private const val TYPE_INT8 = 3
    private const val VARINT = 0
    private const val FIXED64 = 1
    private const val LENGTH_DELIMITED = 2
    private const val FIXED32 = 5

    private const val ALIGNMENT = 4096L
    private const val MIN_EXTERNAL_SIZE = 4096

    /** [start] is where the field begins, its content is from [from] until [to]. [value] is only set for numbers. */
    private class Field(val number: Int, val start: Int, val from: Int, val to: Int, val value: Long)

    private class Node(val field: Field, val inputs: List<String>, val outputs: List<String>, val type: String)
    /** The values are either [data], or [lists] of floats or integers. */
    private class Tensor(val field: Field, val name: String, val dimensions: List<Int>, val type: Int, val data: Field?, val lists: List<Field>)
    private class Layer(val input: String, val output: String, val weights: Weights)
    private class Weights(val name: String, val values: Tensor, val zeroPoints: Tensor?, val scales: Tensor)

    /**
     * Writes large weights to the separate file [weights], which must be in the same directory as [target]. Android can then
     * read them from the file when necessary instead of keeping them in memory.
     * Throws [IOException] if there are not [expectedLayers] to convert, or if it's no model.
     */
    fun convert(source: File, target: File, weights: File, expectedLayers: Int) {
        try {
            RandomAccessFile(source, "r").use { file ->
                // mapped, so it does not need memory
                val bytes = file.channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length()).order(ByteOrder.LITTLE_ENDIAN)
                weights.outputStream().use { weightsOutput ->
                    val external = WeightsFile(weights.name, weightsOutput.buffered(1 shl 16))
                    val model = convert(bytes, external, expectedLayers)
                    external.output.flush()
                    weightsOutput.fd.sync()
                    target.writeBytes(model)
                }
            }
        } catch (e: RuntimeException) { // damaged data
            throw IOException(e)
        }
    }

    private class WeightsFile(val name: String, val output: OutputStream) {
        private var size = 0L

        /** Returns the position of what [write] writes. */
        fun add(length: Int, write: OutputStream.() -> Unit): Long {
            val padding = (ALIGNMENT - size % ALIGNMENT) % ALIGNMENT
            output.write(ByteArray(padding.toInt()))
            output.write()
            size += padding + length
            return size - length
        }
    }

    private fun convert(bytes: ByteBuffer, external: WeightsFile, expectedLayers: Int): ByteArray {
        val modelFields = bytes.fields(0, bytes.limit())
        val graph = modelFields.single { it.number == MODEL_GRAPH }
        val fields = bytes.fields(graph.from, graph.to)
        val nodes = fields.filter { it.number == GRAPH_NODE }.map { bytes.node(it) }
        val tensors = fields.filter { it.number == GRAPH_INITIALIZER }.map { bytes.tensor(it) }.associateBy { it.name }
        val producers = nodes.flatMap { node -> node.outputs.map { it to node } }.toMap()

        val layers = nodes.mapNotNull { node -> findLayer(node, producers, tensors)?.let { node to it } }.toMap()
        if (layers.size != expectedLayers) throw IOException("${layers.size} instead of $expectedLayers layers")

        // what is still used, from the end to the start
        val used = fields.filter { it.number == GRAPH_OUTPUT }.mapTo(HashSet()) { output ->
            bytes.text(bytes.fields(output.from, output.to).first { it.number == OUTPUT_NAME })
        }
        val usedNodes = nodes.asReversed().filterTo(HashSet()) { node ->
            val isUsed = node.outputs.any { it in used }
            if (isUsed) used.addAll(layers[node]?.let { listOf(it.input, it.weights.name) } ?: node.inputs)
            isUsed
        }

        val newGraph = ByteArrayOutputStream()
        val nodesByField = nodes.associateBy { it.field }
        val tensorsByField = tensors.values.associateBy { it.field }
        for (field in fields) {
            val node = nodesByField[field]
            val tensor = tensorsByField[field]
            val data = tensor?.data
            when {
                node != null && node !in usedNodes || tensor != null && tensor.name !in used -> { }
                node != null && node in layers -> newGraph.writeMessage(GRAPH_NODE, matMul(layers.getValue(node)))
                data != null && data.to - data.from >= MIN_EXTERNAL_SIZE -> {
                    val position = external.add(data.to - data.from) { copy(bytes, data.from, data.to) }
                    newGraph.writeMessage(GRAPH_INITIALIZER, externalTensor(tensor.name, tensor, tensor.type, external, position, data.to - data.from))
                }
                else -> newGraph.copy(bytes, field.start, field.to)
            }
        }
        for (weights in layers.values.map { it.weights }.distinctBy { it.name }) {
            val length = weights.values.dimensions.size(4)
            val position = external.add(length) { writeWeights(bytes, weights) }
            newGraph.writeMessage(GRAPH_INITIALIZER, externalTensor(weights.name, weights.values, TYPE_FLOAT, external, position, length))
        }

        return message {
            for (field in modelFields)
                if (field == graph) writeMessage(MODEL_GRAPH, newGraph.toByteArray()) else copy(bytes, field.start, field.to)
        }
    }

    private fun List<Int>.size(start: Int) = fold(start) { size, dimension -> Math.multiplyExact(size, dimension) }

    private fun findLayer(node: Node, producers: Map<String, Node>, tensors: Map<String, Tensor>): Layer? {
        fun find(product: String, scale: String): Layer? {
            val cast = producers[product]?.takeIf { it.type == "Cast" } ?: return null
            val multiplication = producers[cast.inputs[0]]?.takeIf { it.type == "MatMulInteger" && it.inputs.size >= 3 } ?: return null
            val quantization = producers[multiplication.inputs[0]]?.takeIf { it.type == "DynamicQuantizeLinear" && it.outputs.size == 3 } ?: return null
            if (multiplication.inputs[0] != quantization.outputs[0] || multiplication.inputs[2] != quantization.outputs[2]) return null
            val scales = producers[scale]?.takeIf { it.type == "Mul" && it.inputs.size == 2 } ?: return null
            if (quantization.outputs[1] !in scales.inputs) return null
            val weightScale = tensors[scales.inputs.first { it != quantization.outputs[1] }] ?: return null
            val values = tensors[multiplication.inputs[1]] ?: return null
            val zeroPoint = multiplication.inputs.getOrNull(3)?.takeIf { it.isNotEmpty() }?.let { tensors[it] ?: return null }
            if (values.dimensions.size != 2) return null
            return Layer(quantization.inputs[0], node.outputs[0], Weights(values.name + "_float", values, zeroPoint, weightScale))
        }
        if (node.type != "Mul" || node.inputs.size != 2) return null
        return find(node.inputs[0], node.inputs[1]) ?: find(node.inputs[1], node.inputs[0])
    }

    // ---- writing ----

    private fun matMul(layer: Layer) = message {
        writeText(NODE_INPUT, layer.input)
        writeText(NODE_INPUT, layer.weights.name)
        writeText(NODE_OUTPUT, layer.output)
        writeText(NODE_TYPE, "MatMul")
    }

    /** A tensor with the dimensions of [like] and its values in the other file. */
    private fun externalTensor(name: String, like: Tensor, type: Int, file: WeightsFile, position: Long, length: Int) = message {
        for (dimension in like.dimensions) writeNumber(TENSOR_DIMENSIONS, dimension)
        writeNumber(TENSOR_TYPE, type)
        writeText(TENSOR_NAME, name)
        for ((key, value) in listOf("location" to file.name, "offset" to "$position", "length" to "$length"))
            writeMessage(TENSOR_EXTERNAL_DATA, message { writeText(1, key); writeText(2, value) })
        writeNumber(TENSOR_DATA_LOCATION, EXTERNAL)
    }

    private fun OutputStream.writeWeights(bytes: ByteBuffer, weights: Weights) {
        val columns = weights.values.dimensions[1]
        val count = weights.values.dimensions.size(1)
        val data = weights.values.data ?: throw IOException("weights")
        val isSigned = weights.values.type == TYPE_INT8
        val scales = bytes.floats(weights.scales)
        val zeroPoints = weights.zeroPoints?.let { bytes.integers(it) } ?: IntArray(1)
        if (data.to - data.from != count || !isSigned && weights.values.type != TYPE_UINT8
            || scales.size != 1 && scales.size != columns || zeroPoints.size != 1 && zeroPoints.size != columns) throw IOException("weights")
        val row = ByteBuffer.allocate(columns * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (start in data.from until data.to step columns) {
            row.clear()
            for (column in 0 until columns) {
                val value = bytes.get(start + column).toInt().let { if (isSigned) it else it and 0xff }
                row.putFloat((value - zeroPoints[column % zeroPoints.size]) * scales[column % scales.size])
            }
            write(row.array())
        }
    }

    private fun message(write: ByteArrayOutputStream.() -> Unit) = ByteArrayOutputStream().apply(write).toByteArray()

    private fun OutputStream.writeVarint(number: Int) {
        var rest = number
        while (rest >= 0x80) {
            write(rest and 0x7f or 0x80)
            rest = rest ushr 7
        }
        write(rest)
    }

    private fun OutputStream.writeNumber(field: Int, number: Int) {
        writeVarint(field shl 3 or VARINT)
        writeVarint(number)
    }

    private fun OutputStream.writeMessage(field: Int, content: ByteArray) {
        writeVarint(field shl 3 or LENGTH_DELIMITED)
        writeVarint(content.size)
        write(content)
    }

    private fun OutputStream.writeText(field: Int, text: String) = writeMessage(field, text.toByteArray())

    private fun OutputStream.copy(bytes: ByteBuffer, from: Int, to: Int) {
        val buffer = ByteArray(1 shl 16)
        val source = bytes.duplicate()
        source.position(from)
        while (source.position() < to) {
            val count = minOf(buffer.size, to - source.position())
            source.get(buffer, 0, count)
            write(buffer, 0, count)
        }
    }

    // ---- reading ----

    private fun ByteBuffer.fields(from: Int, to: Int): List<Field> {
        val fields = mutableListOf<Field>()
        val reader = Reader(this, from)
        while (reader.position < to) {
            val start = reader.position
            val tag = reader.varint().toInt()
            var value = 0L
            var contentStart = reader.position
            val length = when (tag and 7) {
                VARINT -> { value = reader.varint(); (reader.position - contentStart).toLong() }
                FIXED64 -> 8
                FIXED32 -> 4
                LENGTH_DELIMITED -> reader.varint().also { contentStart = reader.position }
                else -> throw IOException("unknown type")
            }
            if (length < 0 || length > to - contentStart) throw IOException("wrong length")
            reader.position = contentStart + length.toInt()
            fields.add(Field(tag ushr 3, start, contentStart, reader.position, value))
        }
        return fields
    }

    private fun ByteBuffer.text(field: Field): String {
        val text = ByteArray(field.to - field.from) { get(field.from + it) }
        return text.toString(Charsets.UTF_8)
    }

    private fun ByteBuffer.node(field: Field): Node {
        val fields = fields(field.from, field.to)
        return Node(field, fields.filter { it.number == NODE_INPUT }.map { text(it) },
            fields.filter { it.number == NODE_OUTPUT }.map { text(it) }, fields.firstOrNull { it.number == NODE_TYPE }?.let { text(it) }.orEmpty())
    }

    private fun ByteBuffer.tensor(field: Field): Tensor {
        val fields = fields(field.from, field.to)
        return Tensor(field, text(fields.first { it.number == TENSOR_NAME }),
            fields.filter { it.number == TENSOR_DIMENSIONS }.map { Math.toIntExact(it.value) },
            fields.first { it.number == TENSOR_TYPE }.value.toInt(), fields.firstOrNull { it.number == TENSOR_DATA },
            fields.filter { it.number == TENSOR_FLOATS || it.number == TENSOR_INTEGERS })
    }

    private fun ByteBuffer.floats(tensor: Tensor): FloatArray {
        if (tensor.type != TYPE_FLOAT) throw IOException("scale")
        return (listOfNotNull(tensor.data) + tensor.lists).flatMap { it.from until it.to step 4 }.map { getFloat(it) }.toFloatArray()
    }

    private fun ByteBuffer.integers(tensor: Tensor): IntArray {
        if (tensor.type != TYPE_UINT8 && tensor.type != TYPE_INT8) throw IOException("zero point")
        val values = tensor.data?.let { data -> (data.from until data.to).map { get(it).toInt() } } ?: tensor.lists.flatMap { list ->
            val reader = Reader(this, list.from)
            buildList { while (reader.position < list.to) add(reader.varint().toInt()) }
        }
        return values.map { if (tensor.type == TYPE_INT8) it.toByte().toInt() else it and 0xff }.toIntArray()
    }

    private class Reader(private val bytes: ByteBuffer, var position: Int) {
        fun varint(): Long {
            var value = 0L
            var shift = 0
            while (shift < 64) {
                val byte = bytes.get(position++).toInt()
                value = value or ((byte and 0x7f).toLong() shl shift)
                if (byte and 0x80 == 0) return value
                shift += 7
            }
            throw IOException("number too long")
        }
    }
}
