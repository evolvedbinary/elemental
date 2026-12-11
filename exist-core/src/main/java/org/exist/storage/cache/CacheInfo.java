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

public interface CacheInfo {
    enum CacheType {
        BTREE,
        DATA
    }

    /**
     * Returns the type of this cache. Should be one of the
     * constants defined in {@link CacheType}.
     *
     * @return the type of this cache
     */
    CacheType getType();

    /**
     * Get the size of this cache.
     *
     * @return size
     */
    int getBuffers();

    /**
     * Returns the factor by which the cache should grow
     * if it can be resized. The returned factor f will be
     * between 0 and 2. A value smaller or equal to 1 means the cache
     * can't grow, 1.5 means it grows by 50 percent. A cache with
     * growth factor &lt;= 1.0 can also not be shrinked.
     *
     * A cache is resized by the {@link org.exist.storage.DefaultCacheManager}.
     *
     * @return growth factor
     */
    double getGrowthFactor();

    /**
     * Get the number of times where an object has been successfully
     * loaded from the cache.
     *
     * @return number of times where an object has been successfully
     * loaded from the cache.
     */
    int getHits();

    /**
     * Get the number of times where an object could not be
     * found in the cache.
     *
     * @return number of times where an object could not be
     * found in the cache
     */
    int getFails();

    /**
     * Get the load factor if the cache
     *
     * @return The load factor
     */
    int getLoad();

    /**
     * Gets the name of the cache
     *
     * @return The name of the cache
     */
    String getName();

    /**
     * Get the number of buffers currently used.
     * @return number of buffers currently used.
     */
    int getUsedBuffers();
}
