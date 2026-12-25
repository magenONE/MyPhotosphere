package org.myphotosphere.app

import kotlin.math.abs

class OrientationHistory(private val capacity: Int = 512) {
    private val times = LongArray(capacity)
    private val matrices = Array(capacity) { FloatArray(9) }
    private var count = 0
    private var head = 0

    fun add(timestampNs: Long, r: FloatArray) {
        times[head] = timestampNs
        System.arraycopy(r, 0, matrices[head], 0, 9)
        head = (head + 1) % capacity
        if (count < capacity) count++
    }

    // Matrice più vicina all'istante richiesto; null se non ce n'è una abbastanza vicina.
    fun nearest(timestampNs: Long, maxGapNs: Long): FloatArray? {
        var bestIndex = -1
        var bestDiff = Long.MAX_VALUE
        for (i in 0 until count) {
            val d = abs(times[i] - timestampNs)
            if (d < bestDiff) {
                bestDiff = d
                bestIndex = i
            }
        }
        if (bestIndex < 0 || bestDiff > maxGapNs) return null
        return matrices[bestIndex].copyOf()
    }
}