package com.picpocket.app.data.model

/**
 * Device-local policy for a document's page files. Deliberately not part of the
 * synced metadata: keeping a document on the phone should not pin it on a
 * tablet.
 */
enum class LocalContentPolicy {
    /** Keep local while recently used; evict after the configured retention period. */
    AUTO,

    /** Always keep the page files on this device. */
    PINNED,

    /** Cloud-only until the user changes the policy; every successful sync re-evicts it. */
    STASHED,
}
