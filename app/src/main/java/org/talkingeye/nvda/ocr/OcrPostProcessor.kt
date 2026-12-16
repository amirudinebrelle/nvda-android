package org.talkingeye.nvda.ocr

import java.text.Bidi
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure JVM preprocessing, DBNet bounding-box extraction, CTC decoding, and BiDi
 * text normalization for PP-OCR ONNX models (v3 / v4 / v5 / v6).
 *
 * Operates directly on ARGB `IntArray` pixel buffers so Android `Bitmap` and JVM
 * desktop unit tests execute the exact same pipeline with zero duplication.
 */
internal object OcrPostProcessor {

    data class TextBox(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val score: Float,
    ) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
    }

    data class DetTensor(
        val data: FloatArray,
        val detWidth: Int,
        val detHeight: Int,
        val scaledWidth: Int,
        val scaledHeight: Int,
        val srcWidth: Int,
        val srcHeight: Int,
    )

    data class RecTensor(
        val data: FloatArray,
        val batchWidth: Int,
        val targetHeight: Int,
        val channels: Int,
    )

    data class DecodedLine(
        val text: String,
        val confidence: Float,
    )

    /**
     * Prepares a BGR NCHW normalized `[1, 3, detH, detW]` tensor for PP-OCR DBNet.
     * Caps max dimension at [maxSideLen] while padding small crops cleanly to a multiple of 32
     * for predictable mobile latency across any screen size.
     */
    fun prepareDetTensor(
        argb: IntArray,
        srcWidth: Int,
        srcHeight: Int,
        maxSideLen: Int = 960,
        minPaddedSide: Int = 32,
    ): DetTensor {
        val maxDim = max(srcWidth, srcHeight).coerceAtLeast(1)
        val scale = if (maxDim > maxSideLen) maxSideLen.toFloat() / maxDim.toFloat() else 1f
        val scaledW = max(1, (srcWidth * scale).roundToInt())
        val scaledH = max(1, (srcHeight * scale).roundToInt())
        val detW = max(minPaddedSide, ((scaledW + 31) / 32) * 32)
        val detH = max(minPaddedSide, ((scaledH + 31) / 32) * 32)

        val planeSize = detW * detH
        val tensor = FloatArray(3 * planeSize) { 0f }
        val bOffset = 0
        val gOffset = planeSize
        val rOffset = 2 * planeSize

        for (y in 0 until scaledH) {
            val sy = min(srcHeight - 1, (y * srcHeight) / scaledH)
            val rowBase = y * detW
            val srcRowBase = sy * srcWidth
            for (x in 0 until scaledW) {
                val sx = min(srcWidth - 1, (x * srcWidth) / scaledW)
                val px = argb[srcRowBase + sx]
                val r = ((px shr 16) and 0xFF) / 127.5f - 1f
                val g = ((px shr 8) and 0xFF) / 127.5f - 1f
                val b = (px and 0xFF) / 127.5f - 1f
                val dstIdx = rowBase + x
                // OpenCV / PaddleOCR channel order is BGR with mean=0.5, std=0.5.
                tensor[bOffset + dstIdx] = b
                tensor[gOffset + dstIdx] = g
                tensor[rOffset + dstIdx] = r
            }
        }
        return DetTensor(tensor, detW, detH, scaledW, scaledH, srcWidth, srcHeight)
    }

    /**
     * Connected-component DBNet threshold extraction over `[1, 1, detH, detW]` map.
     * Expands regions by [unclipRatio], rescales to original image coordinates, and merges
     * horizontally adjacent fragments on the same visual line.
     */
    fun extractTextBoxes(
        probMap: FloatArray,
        detTensor: DetTensor,
        thresh: Float = 0.3f,
        boxThresh: Float = 0.5f,
        unclipRatio: Float = 1.6f,
        minBoxSize: Int = 3,
    ): List<TextBox> {
        val w = detTensor.detWidth
        val h = detTensor.detHeight
        if (probMap.size < w * h || w <= 0 || h <= 0) return emptyList()

        val visited = BooleanArray(w * h)
        val queue = IntArray(w * h)
        val boxes = ArrayList<TextBox>()
        val toSrcX = detTensor.srcWidth.toFloat() / detTensor.scaledWidth.coerceAtLeast(1).toFloat()
        val toSrcY = detTensor.srcHeight.toFloat() / detTensor.scaledHeight.coerceAtLeast(1).toFloat()

        for (startY in 0 until h) {
            val rowOff = startY * w
            for (startX in 0 until w) {
                val startIdx = rowOff + startX
                if (visited[startIdx] || probMap[startIdx] <= thresh) continue

                visited[startIdx] = true
                var head = 0
                var tail = 0
                queue[tail++] = startIdx

                var minX = startX
                var maxX = startX
                var minY = startY
                var maxY = startY
                var scoreSum = 0f
                var pixelCount = 0

                while (head < tail) {
                    val cur = queue[head++]
                    val cx = cur % w
                    val cy = cur / w
                    scoreSum += probMap[cur]
                    pixelCount++
                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy

                    for (dy in -1..1) {
                        val ny = cy + dy
                        if (ny !in 0 until h) continue
                        val nRow = ny * w
                        for (dx in -1..1) {
                            if (dx == 0 && dy == 0) continue
                            val nx = cx + dx
                            if (nx !in 0 until w) continue
                            val nIdx = nRow + nx
                            if (!visited[nIdx] && probMap[nIdx] > thresh) {
                                visited[nIdx] = true
                                queue[tail++] = nIdx
                            }
                        }
                    }
                }

                val boxW = maxX - minX + 1
                val boxH = maxY - minY + 1
                if (boxW < minBoxSize || boxH < minBoxSize) continue
                val meanScore = scoreSum / pixelCount.toFloat()
                if (meanScore < boxThresh) continue

                // Approximate DBNet Vatti unclip offset: distance = area * unclip_ratio / perimeter
                val area = (boxW * boxH).toFloat()
                val perimeter = 2f * (boxW + boxH).toFloat()
                val distance = (area * (unclipRatio - 1f)) / max(1f, perimeter)
                val expX = distance * 1.15f
                val expY = distance * 1.15f

                val left = ((minX - expX) * toSrcX).roundToInt().coerceIn(0, detTensor.srcWidth - 1)
                val top = ((minY - expY) * toSrcY).roundToInt().coerceIn(0, detTensor.srcHeight - 1)
                val right = ((maxX + 1 + expX) * toSrcX).roundToInt().coerceIn(left + 1, detTensor.srcWidth)
                val bottom = ((maxY + 1 + expY) * toSrcY).roundToInt().coerceIn(top + 1, detTensor.srcHeight)
                boxes.add(TextBox(left, top, right, bottom, meanScore))
            }
        }
        return sortAndMergeLineBoxes(boxes)
    }

    /**
     * Groups boxes into reading lines top-to-bottom and merges tight same-line word fragments
     * while preserving clean LTR / RTL reading order.
     */
    fun sortAndMergeLineBoxes(rawBoxes: List<TextBox>): List<TextBox> {
        if (rawBoxes.isEmpty()) return emptyList()
        val sortedByTop = rawBoxes.sortedWith(compareBy<TextBox> { it.top }.thenBy { it.left })
        val lines = ArrayList<MutableList<TextBox>>()
        for (box in sortedByTop) {
            val cy = (box.top + box.bottom) * 0.5f
            val targetLine = lines.firstOrNull { line ->
                val ref = line.first()
                val refH = max(1, ref.height)
                val refCy = (ref.top + ref.bottom) * 0.5f
                kotlin.math.abs(cy - refCy) <= refH * 0.55f
            }
            if (targetLine != null) {
                targetLine.add(box)
            } else {
                lines.add(mutableListOf(box))
            }
        }

        val merged = ArrayList<TextBox>(rawBoxes.size)
        val sortedLines = lines.sortedBy { line -> line.minOf { it.top } }
        for (line in sortedLines) {
            val ordered = line.sortedBy { it.left }
            var cur = ordered.first()
            for (i in 1 until ordered.size) {
                val next = ordered[i]
                val avgH = (cur.height + next.height) * 0.5f
                val gap = next.left - cur.right
                val vOverlap = min(cur.bottom, next.bottom) - max(cur.top, next.top)
                if (gap <= avgH * 0.8f && vOverlap >= min(cur.height, next.height) * 0.35f) {
                    cur = TextBox(
                        left = min(cur.left, next.left),
                        top = min(cur.top, next.top),
                        right = max(cur.right, next.right),
                        bottom = max(cur.bottom, next.bottom),
                        score = (cur.score + next.score) * 0.5f,
                    )
                } else {
                    merged.add(cur)
                    cur = next
                }
            }
            merged.add(cur)
        }
        return merged
    }

    /**
     * Crops [box] and encodes `[1, targetC, targetH, width]` BGR tensor normalized with mean=0.5, std=0.5.
     */
    fun prepareRecTensor(
        argb: IntArray,
        srcWidth: Int,
        srcHeight: Int,
        box: TextBox,
        channels: Int = 3,
        targetHeight: Int = 48,
        minWidth: Int = 32,
        maxWidth: Int = 1280,
    ): RecTensor {
        val cropW = (box.right - box.left).coerceAtLeast(1)
        val cropH = (box.bottom - box.top).coerceAtLeast(1)
        val ratio = cropW.toFloat() / cropH.toFloat()
        val resizedW = ceil(targetHeight * ratio).toInt().coerceIn(1, maxWidth)
        val batchW = max(resizedW, minWidth)
        val planeSize = targetHeight * batchW
        val tensor = FloatArray(channels * planeSize) { 0f }

        for (y in 0 until targetHeight) {
            val sy = (box.top + (y * cropH) / targetHeight).coerceIn(0, srcHeight - 1)
            val dstRow = y * batchW
            val srcRow = sy * srcWidth
            for (x in 0 until resizedW) {
                val sx = (box.left + (x * cropW) / resizedW).coerceIn(0, srcWidth - 1)
                val px = argb[srcRow + sx]
                val dstIdx = dstRow + x
                if (channels == 1) {
                    val r = ((px shr 16) and 0xFF)
                    val g = ((px shr 8) and 0xFF)
                    val b = (px and 0xFF)
                    val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 127.5f - 1f
                    tensor[dstIdx] = lum
                } else {
                    tensor[dstIdx] = (px and 0xFF) / 127.5f - 1f
                    tensor[planeSize + dstIdx] = ((px shr 8) and 0xFF) / 127.5f - 1f
                    tensor[2 * planeSize + dstIdx] = ((px shr 16) and 0xFF) / 127.5f - 1f
                }
            }
        }
        return RecTensor(tensor, batchW, targetHeight, channels)
    }

    /**
     * Dynamically aligns character list length against actual ONNX output logit class count.
     */
    fun buildCharacterTable(rawDictLines: List<String>, numClasses: Int): List<String> {
        val table = ArrayList<String>(rawDictLines.size + 2)
        table.add("blank")
        table.addAll(rawDictLines)
        if (table.size < numClasses) {
            table.add(" ")
        }
        return table
    }

    /**
     * Standard PP-OCR CTC greedy decoder (`logits[t * numClasses + c]`).
     */
    fun decodeCtc(
        logits: FloatArray,
        timeSteps: Int,
        numClasses: Int,
        charTable: List<String>,
    ): DecodedLine {
        if (timeSteps <= 0 || numClasses <= 1 || charTable.isEmpty()) return DecodedLine("", 0f)
        val sb = StringBuilder()
        var lastIdx = -1
        var scoreSum = 0f
        var count = 0

        for (t in 0 until timeSteps) {
            val base = t * numClasses
            if (base + numClasses > logits.size) break
            var bestIdx = 0
            var bestVal = logits[base]
            for (c in 1 until numClasses) {
                val v = logits[base + c]
                if (v > bestVal) {
                    bestVal = v
                    bestIdx = c
                }
            }
            if (bestIdx != 0 && bestIdx != lastIdx) {
                if (bestIdx < charTable.size) {
                    sb.append(charTable[bestIdx])
                }
                scoreSum += bestVal
                count++
            }
            lastIdx = bestIdx
        }
        val avgConf = if (count > 0) scoreSum / count.toFloat() else 0f
        return DecodedLine(sb.toString().trim(), avgConf)
    }

    /**
     * Converts visual-LTR CTC output containing RTL scripts (Arabic/Hebrew/Persian/Urdu) back
     * into logical reading order using `java.text.Bidi`, leaving pure-LTR text untouched.
     */
    fun visualToLogicalIfRtl(text: String): String {
        if (text.isEmpty()) return text
        val hasRtl = text.any { ch ->
            val dir = Character.getDirectionality(ch)
            dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT ||
                dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC ||
                dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_EMBEDDING ||
                dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_OVERRIDE
        }
        if (!hasRtl) return text

        // Visual-LTR CTC output lists rightmost logical RTL characters at the end of an RTL run.
        // Splitting into directional runs and reversing pure RTL character runs while keeping LTR/numeric
        // tokens forward restores logical order cleanly for TTS without needing python-bidi.
        val trimmed = text.trim()
        val bidi = Bidi(trimmed, Bidi.DIRECTION_LEFT_TO_RIGHT)
        val runCount = bidi.runCount
        if (runCount <= 1) {
            return reverseCodePoints(trimmed)
        }
        val tokens = ArrayList<String>(runCount)
        for (r in 0 until runCount) {
            val start = bidi.getRunStart(r)
            val limit = bidi.getRunLimit(r)
            val slice = trimmed.substring(start, limit)
            val level = bidi.getRunLevel(r)
            tokens.add(if (level % 2 == 1) reverseCodePoints(slice) else slice)
        }
        return tokens.asReversed().joinToString("").trim()
    }

    private fun reverseCodePoints(input: String): String {
        val cps = ArrayList<Int>(input.length)
        var i = 0
        while (i < input.length) {
            val cp = input.codePointAt(i)
            cps.add(cp)
            i += Character.charCount(cp)
        }
        val sb = StringBuilder(input.length)
        for (idx in cps.indices.reversed()) {
            sb.appendCodePoint(cps[idx])
        }
        return sb.toString()
    }
}
