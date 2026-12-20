package net.kigawa.recl.core.ontology

/**
 * Cross-domain classification of a Context. A domain answers "which part of the world is this
 * about", independently of [net.kigawa.recl.core.ContextKind] (what kind of claim it is) and of
 * scopes used for relevance filtering. Domain is classification, never an authorization grant —
 * the same rule that applies to scopes (docs/design.md §3).
 *
 * Declaration order is part of the contract: it is the deterministic tie-break when seed-rule
 * inference produces equal votes (see DomainClassifier).
 */
enum class KnowledgeDomain {
    /** Clusters, deployments, storage, upgrades, node health. */
    INFRA,
    /** Game rules, content, and design (RpgCore, Kizuna, fishing). */
    GAME,
    /** Models, inference, ML products. */
    AI_ML,
    /** Product code and features of shipped services (vorelis, qorynth, latte-ai). */
    PRODUCT,
    /** Business plans, pitches, markets. */
    BUSINESS,
    /** Daily-life facts (housing, food, habits). */
    PERSONAL,
    /** Money, billing, contracts. */
    FINANCE,
    /** How-to knowledge about tools and platforms. */
    HOWTO,
    /** Development of recl itself (the memory service). */
    META;

    companion object {
        /** Case-insensitive lookup used by `domain:` scopes. */
        fun find(name: String): KnowledgeDomain? =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }
}
