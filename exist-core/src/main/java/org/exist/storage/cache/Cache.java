/*
 * eXist-db Open Source Native XML Database
 * Copyright (C) 2001 The eXist-db Authors
 *
 * info@exist-db.org
 * http://www.exist-db.org
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 2.1 of the License, or (at your option) any later version.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this library; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301  USA
 */
package org.exist.storage.cache;

import org.exist.storage.CacheManager;

/**
 * Base interface for all cache implementations that are used for
 * buffering btree and data pages.
 * 
 * @author <a href="mailto:wolfgang@exist-db.org">Wolfgang</a>
 *
 * @param <T> The type that implements {@link Cacheable}
 */
public interface Cache<T extends Cacheable> extends CacheInfo {

    /**
     * Add the item to the cache. If it is already in the cache,
     * update the references.
     * 
     * @param item The item to add to the cache
     */
    void add(T item);

    /**
     * Add the item to the cache. If it is already in the cache,
     * update the references.
     * 
     * @param item The item to add to the cache
     * @param initialRefCount the initial reference count for the item
     */
    void add(T item, int initialRefCount);

    /**
     * Retrieve an item from the cache.
     * 
     * @param item The item to retrieve from the cache
     * @return the item in the cache or null if it does not exist.
     */
    T get(T item);

    /**
     * Retrieve an item by its key.
     * 
     * @param key a unique key, usually the page number
     * @return the item in the cache or null if it does not exist.
     */
    T get(long key);

    /**
     * Remove an item from the cache.
     * 
     * @param item The item to remove from the cache
     */
    void remove(T item);

    /**
     * Returns true if the cache contains any dirty
     * items that need to be written to disk.
     *
     * @return true if there are dirty items
     */
    boolean hasDirtyItems();

    /**
     * Call release on all items, but without
     * actually removing them from the cache.
     * 
     * This gives the items a chance to write all
     * unwritten data to disk.
     * @return true if flush was successful otherwise false
     */

    boolean flush();


    /**
     * Resize the cache. This method is called by the
     * {@link org.exist.storage.DefaultCacheManager}. The newSize parameter
     * can either be larger or smaller than the current
     * cache size.
     * 
     * @param newSize the new size of the cache.
     */
    void resize(int newSize);

    /**
     * Set the CacheManager object that controls this cache.
     * 
     * @param manager The cache manager
     */
    void setCacheManager(CacheManager manager);
}