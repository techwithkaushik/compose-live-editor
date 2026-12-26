package com.techwithkaushik.composeliveeditor.editor

object ResourceVisibility {
    enum class Mode { TRANSITIVE, NON_TRANSITIVE }
    sealed class Resolution {
        data class Owned(val module: String): Resolution()
        data class Ambiguous(val modules: Set<String>): Resolution()
        object Unknown: Resolution()
    }
    class Resolver(
        private val graph: ResourceModuleIndex.Graph,
        private val index: ResourceOwnershipIndex.Index,
        private val mode: Mode
    ) {
        fun reachable(module: String): Set<String> {
            require(module in graph.modules)
            val visited = linkedSetOf<String>()
            val pending = java.util.ArrayDeque<String>()
            pending.add(module)
            while (!pending.isEmpty()) {
                val next = pending.removeFirst()
                if (visited.add(next)) graph.modules.getValue(next).dependencies.forEach { pending.add(it) }
            }
            return visited
        }
        private fun resolveOwners(type: String, name: String, visible: Set<String>): Resolution {
            val owners = index.owners(type,name).intersect(visible)
            return when (owners.size) {
                0 -> Resolution.Unknown
                1 -> Resolution.Owned(owners.single())
                else -> Resolution.Ambiguous(owners)
            }
        }
        fun localDeclaration(module: String, type: String, name: String): Resolution =
            resolveOwners(type,name,setOf(module))
        fun xml(module: String, type: String, name: String): Resolution =
            resolveOwners(type,name,reachable(module))
        // A package-qualified XML reference selects a declaration in that namespace,
        // not the merged or transitive R class of the consuming module.
        fun xmlQualified(consumer: String, namespace: String, type: String, name: String): Resolution {
            val candidates = graph.modules.values.filter { it.namespace == namespace }
            if (candidates.isEmpty()) return Resolution.Unknown
            if (candidates.size != 1) return Resolution.Ambiguous(candidates.map { it.path }.toSet())
            val owner = candidates.single().path
            if (owner !in reachable(consumer)) return Resolution.Unknown
            return resolveOwners(type,name,setOf(owner))
        }
        fun code(consumer: String, rNamespace: String, type: String, name: String): Resolution {
            val accessible = reachable(consumer)
            val candidates = graph.modules.values.filter { it.namespace == rNamespace && it.path in accessible }
            if (candidates.isEmpty()) return Resolution.Unknown
            if (candidates.size != 1) return Resolution.Ambiguous(candidates.map { it.path }.toSet())
            val owner = candidates.single().path
            val visible = if (mode == Mode.NON_TRANSITIVE) setOf(owner) else reachable(owner)
            return resolveOwners(type,name,visible)
        }
        fun affectedConsumers(owner: String): Set<String> = graph.consumers(owner)
        fun collisionCandidates(owner: String, type: String, newName: String): List<ResourceOwnershipIndex.Declaration> {
            val visible = affectedConsumers(owner).flatMap { reachable(it) }.toSet()
            return index.conflicts(type,newName,visible)
        }
    }
}
