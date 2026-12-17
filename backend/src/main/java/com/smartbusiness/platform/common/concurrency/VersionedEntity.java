package com.smartbusiness.platform.common.concurrency;

/**
 * Contract for a business aggregate root guarded by an optimistic-lock version.
 *
 * @param <ID> stable aggregate identifier type
 */
public interface VersionedEntity<ID> {

    ID id();

    long version();
}
