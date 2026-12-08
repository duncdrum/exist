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
package org.exist.xmldb;

import org.exist.storage.blob.BlobId;
import org.exist.util.crypto.digest.DigestType;
import org.exist.util.crypto.digest.MessageDigest;

import org.jspecify.annotations.Nullable;
import java.time.Instant;
import java.util.Date;
import java.util.Map;

/**
 * What the server's {@code describeResource} says about a stored resource.
 */
record ResourceDescription(String name, Ownership ownership, boolean binary, long contentLength, @Nullable String mimeType,
        @Nullable Instant created, @Nullable Instant modified, @Nullable BlobId blobId, @Nullable MessageDigest digest) {

    /** Who may do what with the resource; {@code acl} is as received. */
    record Ownership(String owner, String group, int mode, @Nullable Object acl) {
    }

    /** @return the description, or null if the server knows no such resource */
    @Nullable
    static ResourceDescription from(final Map<?, ?> sent) {
        final String name = (String) sent.get("name");
        if (name == null) {
            return null;
        }
        final String type = (String) sent.get("type");
        final Ownership ownership = new Ownership((String) sent.get("owner"), (String) sent.get("group"),
                (Integer) sent.get("permissions"), sent.get("acl"));
        return new ResourceDescription(name, ownership, type != null && !"XMLResource".equals(type), contentLengthOf(sent),
                (String) sent.get("mime-type"), toInstant(sent.get("created")), toInstant(sent.get("modified")),
                blobIdOf(sent), digestOf(sent));
    }

    /** The length, from the 64-bit form where the server sends it; 0 if it sends none. */
    static long contentLengthOf(final Map<?, ?> sent) {
        if (sent.containsKey("content-length-64bit")) {
            final Object length = sent.get("content-length-64bit");
            return length instanceof Long number ? number : Long.parseLong((String) length);
        }
        return sent.containsKey("content-length") ? (Integer) sent.get("content-length") : 0;
    }

    @Nullable
    static Instant toInstant(final Object date) {
        return switch (date) {
            case Instant instant -> instant;
            case Date legacy -> legacy.toInstant();
            case null, default -> null;
        };
    }

    @Nullable
    private static BlobId blobIdOf(final Map<?, ?> sent) {
        return sent.containsKey("blob-id") ? new BlobId((byte[]) sent.get("blob-id")) : null;
    }

    @Nullable
    private static MessageDigest digestOf(final Map<?, ?> sent) {
        if (!sent.containsKey("digest-algorithm") || !sent.containsKey("digest")) {
            return null;
        }
        return new MessageDigest(DigestType.forCommonName((String) sent.get("digest-algorithm")), (byte[]) sent.get("digest"));
    }
}
