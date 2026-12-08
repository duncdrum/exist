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
package org.exist.xmlrpc;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The XML-RPC servlet publishes every public method of {@link RpcConnection}, so moving or removing one changes the
 * API. This records them: each name, with the parameter types of each of its forms.
 */
class RpcPublishedMethodsTest {

    private static final String PUBLISHED = """
            addAccount(String, String, String, List, Boolean, Integer, Map) boolean
            addAccountToGroup(String, String) void
            addGroup(String, Map) boolean
            addGroupManager(String, String) void
            backup(String, String, String, String) boolean
            chgrp(String, String) boolean
            chown(String, String) boolean
            chown(String, String, String) boolean
            compile(String, Map) Map
            compile(byte[], Map) Map
            configureCollection(String, String) boolean
            copyCollection(String, String) boolean
            copyCollection(String, String, String) boolean
            copyCollection(String, String, String, String) boolean
            copyResource(String, String, String) boolean
            copyResource(String, String, String, String) boolean
            createCollection(String) boolean
            createCollection(String, Date) boolean
            createId(String) String
            createResourceId(String) String
            dataBackup(String) boolean
            describeCollection(String) Map
            describeResource(String) Map
            enterServiceMode() boolean
            execute(String, Map) Map
            executeQuery(String, Map) int
            executeQuery(byte[], Map) int
            executeQuery(byte[], String, Map) int
            executeT(String, Map) Map
            existsAndCanOpenCollection(String) boolean
            exitServiceMode() void
            getAccount(String) Map
            getAccounts() List
            getBinaryResource(String) byte[]
            getCollectionDesc(String) Map
            getCollectionListing(String) List
            getContentDigest(String, String) Map
            getCreationDate(String) Date
            getDocType(String) List
            getDocument(String, Map) byte[]
            getDocument(String, String, int) byte[]
            getDocument(String, String, int, String) byte[]
            getDocumentAsString(String, Map) String
            getDocumentAsString(String, int) String
            getDocumentAsString(String, int, String) String
            getDocumentChunk(String, Map) List
            getDocumentChunk(String, int, int) byte[]
            getDocumentData(String, Map) Map
            getDocumentListing() List
            getDocumentListing(String) List
            getGroup(String) Map
            getGroupMembers(String) List
            getGroups() List
            getHits(int) int
            getIndexedElements(String, boolean) List
            getNextChunk(String, int) Map
            getNextExtendedChunk(String, String) Map
            getPermissions(String) Map
            getResourceCount(String) int
            getRestoreTaskEvents(String) List
            getSubCollectionCreationTime(String, String) long
            getSubCollectionPermissions(String, String) Map
            getSubResourcePermissions(String, String) Map
            getTimestamps(String) List
            getVersion() String
            hasCollection(String) boolean
            hasDocument(String) boolean
            hasUserLock(String) String
            isValid(String) boolean
            listCollectionPermissions(String) Map
            listDocumentPermissions(String) Map
            lockResource(String, String) boolean
            moveCollection(String, String, String) boolean
            moveOrCopyCollection(String, String, String, boolean) boolean
            moveOrCopyCollection(String, String, String, boolean, PreserveType) boolean
            moveOrCopyResource(String, String, String, boolean) boolean
            moveOrCopyResource(String, String, String, boolean, PreserveType) boolean
            moveResource(String, String, String) boolean
            parse(String, String) boolean
            parse(String, String, int) boolean
            parse(byte[], String) boolean
            parse(byte[], String, String, int) boolean
            parse(byte[], String, String, int, Date, Date) boolean
            parse(byte[], String, int) boolean
            parse(byte[], String, int, Date, Date) boolean
            parseLocal(String, String, boolean, String) boolean
            parseLocal(String, String, boolean, String, Date, Date) boolean
            parseLocal(String, String, int, String) boolean
            parseLocal(String, String, int, String, Date, Date) boolean
            parseLocalExt(String, String, boolean, String, boolean) boolean
            parseLocalExt(String, String, boolean, String, boolean, Date, Date) boolean
            parseLocalExt(String, String, int, String, int) boolean
            parseLocalExt(String, String, int, String, int, Date, Date) boolean
            printDiagnostics(String, Map) String
            query(String, int, int, Map) String
            query(byte[], int, int, Map) byte[]
            queryP(String, String, String, Map) Map
            queryP(byte[], Map) Map
            queryP(byte[], String, String, Map) Map
            queryPT(byte[], Map) Map
            queryPT(byte[], String, String, Map) Map
            querySummary(String) Map
            querySummary(int) Map
            reindexCollection(String) boolean
            reindexCollection(String, String) boolean
            reindexDocument(String) boolean
            reindexDocument(String, String) boolean
            releaseQueryResult(int) boolean
            releaseQueryResult(int, int) boolean
            remove(String) boolean
            removeAccount(String) boolean
            removeCollection(String) boolean
            removeGroup(String) void
            removeGroupManager(String, String) void
            removeGroupMember(String, String) void
            restore(String, String, boolean) String
            retrieve(String, String) byte[]
            retrieve(String, String, Map) byte[]
            retrieve(int, int, Map) byte[]
            retrieveAll(int, Map) byte[]
            retrieveAllFirstChunk(int, Map) Map
            retrieveAsString(String, String, Map) String
            retrieveFirstChunk(String, String, Map) Map
            retrieveFirstChunk(int, int, Map) Map
            setDocType(String, String, String, String) boolean
            setLastModified(String, long) boolean
            setPermissions(String, String) boolean
            setPermissions(String, String, String, String) boolean
            setPermissions(String, String, String, int) boolean
            setPermissions(String, String, String, int, List) boolean
            setPermissions(String, int) boolean
            setUserPrimaryGroup(String, String) boolean
            shutdown() boolean
            shutdown(String) boolean
            shutdown(long) boolean
            storeBinary(byte[], String, String, boolean) boolean
            storeBinary(byte[], String, String, boolean, Date, Date) boolean
            storeBinary(byte[], String, String, int) boolean
            storeBinary(byte[], String, String, int, Date, Date) boolean
            summary(String) Map
            summary(int) Map
            sync() boolean
            unlockResource(String) boolean
            updateAccount(String, List) boolean
            updateAccount(String, List, String) boolean
            updateAccount(String, String, String, List) boolean
            updateAccount(String, String, String, List, Boolean, Integer, Map) boolean
            updateGroup(String, List, Map) boolean
            upload(String, byte[], int) String
            upload(byte[], int) String
            upload(byte[], int, String, boolean) String
            uploadCompressed(String, byte[], int) String
            uploadCompressed(byte[], int) String
            xupdate(String, byte[]) int
            xupdateResource(String, byte[]) int
            xupdateResource(String, byte[], String) int
            """;

    @Test
    void thePublishedMethodsAreUnchanged() {
        final String published = Arrays.stream(RpcConnection.class.getMethods())
                .filter(method -> method.getDeclaringClass() != Object.class && !Modifier.isStatic(method.getModifiers()))
                .map(RpcPublishedMethodsTest::signature)
                .distinct()
                .sorted()
                .collect(Collectors.joining("\n", "", "\n"));

        assertThat(published).isEqualTo(PUBLISHED);
    }

    private static String signature(final Method method) {
        return Arrays.stream(method.getParameterTypes())
                .map(Class::getSimpleName)
                .collect(Collectors.joining(", ", method.getName() + "(", ") " + method.getReturnType().getSimpleName()));
    }
}
