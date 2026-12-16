package ru.arc.origin.api;

import java.util.UUID;

/** Main-thread service on Spawn. ARC authenticates staff and resolves online UUIDs before calling. */
public interface ArcOriginPillory {
    /** A transfer is requested only after the destination has reserved a free place. */
    record Result(boolean transfer, String message) {}

    /** targetId is absent for list, release or when the target could not be resolved. */
    Result execute(String actor, String language, String[] args, UUID targetId);

    /** Only live sentences and unexpired reservations can redirect a returning player. */
    boolean active(UUID playerId);
}
