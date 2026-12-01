package com.oasisreader.app.ui

/**
 * What each step of a folder path holds (119): going back finds a step as it was left, a step walked
 * into again starts anew. Only the steps of the path on screen are kept.
 */
class LevelMemory<S : Any>(private val fresh: () -> S) {
    private val keys = ArrayList<String>()
    private val states = ArrayList<S>()

    val size: Int get() = states.size

    /** The state of the last step of [path] (first step first). Asking twice for the same path changes nothing. */
    fun at(path: List<String>): S {
        require(path.isNotEmpty())
        var same = 0
        while (same < keys.size && same < path.size && keys[same] == path[same]) same++
        while (keys.size > same) { keys.removeAt(keys.size - 1); states.removeAt(states.size - 1) }
        for (i in same until path.size) { keys.add(path[i]); states.add(fresh()) }
        return states[path.size - 1]
    }
}
