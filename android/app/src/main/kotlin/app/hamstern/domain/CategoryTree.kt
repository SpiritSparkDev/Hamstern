package app.hamstern.domain

import app.hamstern.data.Category

class CategoryTree(val all: List<Category>) {
    private val byId = all.associateBy { it.id }
    private val children = all.filter { it.parentId != null }.groupBy { it.parentId!! }

    val coarse: List<Category> = all.filter { it.level == 1 }
    val mids: List<Category> = all.filter { it.level == 2 }

    operator fun get(id: String?): Category? = id?.let(byId::get)
    fun childrenOf(id: String): List<Category> = children[id].orEmpty()

    /** Die Kategorie selbst und alle darüber. */
    fun path(id: String?): List<Category> = generateSequence(this[id]) { this[it.parentId] }.toList()

    /** Der Bereich (mittlere Ebene), zu dem eine Kategorie gehört. Grobe Kategorien haben keinen. */
    fun mid(id: String?): Category? = path(id).firstOrNull { it.level == 2 }
}
