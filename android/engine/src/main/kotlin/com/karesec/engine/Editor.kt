package com.karesec.engine

/** Kullanıcı düzenlemeleri: öneriyi değiştirmeden yeni bir oturum kopyası döndürür. */
object Editor {
    fun updatePost(s: Session, index: Int, f: (Post) -> Post): Session =
        s.copy(posts = s.posts.mapIndexed { i, p -> if (i == index) f(p) else p })

    /** Sırada bir kareyi sola/sağa kaydırır. */
    fun move(s: Session, index: Int, pos: Int, delta: Int): Session = updatePost(s, index) { p ->
        val to = pos + delta
        if (to !in p.ids.indices) p else p.copy(ids = p.ids.toMutableList().also { val t = it[pos]; it[pos] = it[to]; it[to] = t })
    }

    fun setCrop(s: Session, index: Int, crop: String): Session = updatePost(s, index) { it.copy(crop = crop) }

    /** "Bu fotoğraf kalsın": bir sonraki aramada ve yeniden oluşturmada korunur. */
    fun togglePin(s: Session, id: Long): Session {
        s.items[id]?.let { it.pinned = !it.pinned }
        return s.copy()
    }

    /**
     * "Bu fotoğrafı değiştir": aynı olaydan, setteki diğer karelere benzemeyen en iyi aday.
     * Uygun aday yoksa null döner (oturum değişmez).
     */
    fun replace(s: Session, index: Int, pos: Int, prefs: Prefs, meActive: Boolean): Session? {
        val post = s.posts.getOrNull(index) ?: return null
        val old = post.ids.getOrNull(pos) ?: return null
        val taken = s.posts.flatMap { it.ids }.toSet()
        val next = Composer.replacement(s.items.values, s.request, post, pos, s.replaced + taken, prefs.likedEmbs, meActive, prefs.feedback)
            ?: return null
        s.items[old]?.pinned = false
        val updated = updatePost(s, index) { p -> p.copy(ids = p.ids.map { if (it == old) next else it }, kind = if (p.ids.size > 1) "carousel" else "single") }
        return updated.copy(replaced = s.replaced + old)
    }

    fun like(s: Session, index: Int): Session = updatePost(s, index) { it.copy(liked = true) }
    fun markShared(s: Session, index: Int): Session = updatePost(s, index) { it.copy(shared = true) }
}
