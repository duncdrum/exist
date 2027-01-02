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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.exist.dom.persistent.*;
import org.exist.EXistException;
import org.exist.collections.Collection;
import org.exist.security.ACLPermission;
import org.exist.security.AXSchemaType;
import org.exist.security.Account;
import org.exist.security.EXistSchemaType;
import org.exist.security.Group;
import org.exist.security.Permission;
import org.exist.security.PermissionDeniedException;
import org.exist.security.PermissionFactory;
import org.exist.security.SchemaType;
import org.exist.security.SecurityManager;
import org.exist.security.Subject;
import org.exist.security.internal.aider.ACEAider;
import org.exist.security.internal.aider.GroupAider;
import org.exist.security.internal.aider.UserAider;
import org.exist.storage.*;
import org.exist.storage.lock.Lock.LockMode;
import org.exist.storage.lock.ManagedDocumentLock;
import org.exist.util.*;
import org.exist.xmldb.XmldbURI;
import org.exist.xquery.*;
import org.exist.xquery.value.*;
import java.io.*;
import java.net.URISyntaxException;
import java.util.*;
import java.util.concurrent.*;
import org.jspecify.annotations.Nullable;
import org.xmldb.api.base.*;
import static java.nio.file.StandardOpenOption.*;

/**
 * The accounts, groups, permissions and resource locks of the XML-RPC API. {@link RpcConnection} publishes these
 * methods and passes them on.
 */
final class RpcSecurity {

    private static final Logger LOG = LogManager.getLogger(RpcSecurity.class);

    private final RpcConnection rpc;
    private final XmldbRequestProcessorFactory factory;
    private final Subject user;

    RpcSecurity(final RpcConnection rpc, final XmldbRequestProcessorFactory factory, final Subject user) {
        this.rpc = rpc;
        this.factory = factory;
        this.user = user;
    }

    Map<String, Object> getPermissions(final String name)
            throws EXistException, PermissionDeniedException, URISyntaxException {
        return getPermissions(XmldbURI.xmldbUriFor(name));
    }

    private Map<String, Object> getPermissions(final XmldbURI uri) throws EXistException, PermissionDeniedException {
        return rpc.withDb((broker, transaction) -> {
            try(final Collection collection = broker.openCollection(uri, LockMode.READ_LOCK)) {
                if (collection == null) {
                    try(final LockedDocument lockedDoc = broker.getXMLResource(uri, LockMode.READ_LOCK)) {
                        if (lockedDoc == null) {
                            throw new EXistException("document or collection " + uri + " not found");
                        }
                        final Permission permission = lockedDoc.getDocument().getPermissions();
                        return toMap(permission);
                    }
                } else {
                    final Permission permission = collection.getPermissionsNoLock();
                    return toMap(permission);
                }
            }
        });
    }

    Map<String, Object> getSubCollectionPermissions(final String parentPath, final String name) throws EXistException, PermissionDeniedException, URISyntaxException {
        final XmldbURI uri = XmldbURI.xmldbUriFor(parentPath);
        return rpc.<Map<String, Object>>readCollection(uri).apply((collection, broker, transaction) -> toMap(collection.getChildCollectionEntry(broker, name).getPermissions()));
    }

    Map<String, Object> getSubResourcePermissions(final String parentPath, final String name) throws EXistException, PermissionDeniedException, URISyntaxException {
        final XmldbURI uri = XmldbURI.xmldbUriFor(parentPath);
        return rpc.<Map<String, Object>>readCollection(uri).apply((collection, broker, transaction) -> toMap(collection.getResourceEntry(broker, name).getPermissions()));
    }

    private Map<String, Object> toMap(final Permission permission) {
        final Map<String, Object> result = new HashMap<>();
        result.put("owner", permission.getOwner().getName());
        result.put("group", permission.getGroup().getName());
        result.put("permissions", permission.getMode());

        if (permission instanceof ACLPermission) {
            result.put("acl", getACEs(permission));
        }

        return result;
    }

    Map<String, List<Object>> listDocumentPermissions(final String name)
            throws EXistException, PermissionDeniedException, URISyntaxException {
        return listDocumentPermissions(XmldbURI.xmldbUriFor(name));
    }

    private Map<String, List<Object>> listDocumentPermissions(final XmldbURI collUri) throws EXistException, PermissionDeniedException {
        return rpc.<Map<String, List<Object>>>readCollection(collUri).apply((collection, broker, transaction) -> {
            final Map<String, List<Object>> result = new HashMap<>(collection.getDocumentCount(broker));
            for (final Iterator<DocumentImpl> i = collection.iterator(broker); i.hasNext(); ) {
                final DocumentImpl doc = i.next();

                try(@SuppressWarnings("PMD.UnusedLocalVariable") final ManagedDocumentLock documentLock = broker.getBrokerPool().getLockManager().acquireDocumentReadLock(doc.getURI())) {
                    final Permission perm = doc.getPermissions();
                    result.put(doc.getFileURI().toString(), toList(perm));
                }
            }
            return result;
        });
    }

    Map<String, List<Object>> listCollectionPermissions(final String name)
            throws EXistException, PermissionDeniedException, URISyntaxException {
        return listCollectionPermissions(XmldbURI.xmldbUriFor(name));
    }

    private Map<String, List<Object>> listCollectionPermissions(final XmldbURI collUri)
            throws EXistException, PermissionDeniedException {
        return rpc.<Map<String, List<Object>>>readCollection(collUri).apply((collection, broker, transaction) -> {
            final Map<String, List<Object>> result = new HashMap<>(collection.getChildCollectionCount(broker));
            for (final Iterator<XmldbURI> i = collection.collectionIterator(broker); i.hasNext(); ) {
                final XmldbURI child = i.next();
                final XmldbURI path = collUri.append(child);
                final Collection childColl = broker.getCollection(path);
                final Permission perm = childColl.getPermissionsNoLock();  // NOTE: we already have a READ lock on childColl implicitly
                result.put(child.toString(), toList(perm));
            }
            return result;
        });
    }

    private List<Object> toList(final Permission permission) {
        final List<Object> result = new ArrayList<>(4);
        result.add(permission.getOwner().getName());
        result.add(permission.getGroup().getName());
        result.add(permission.getMode());
        if (permission instanceof ACLPermission) {
            result.add(getACEs(permission));
        }
        return result;
    }

    Map<String, Object> getAccount(final String name) throws EXistException, PermissionDeniedException {
        return rpc.withDb((broker, transaction) -> {
            final Account user = factory.getBrokerPool().getSecurityManager().getAccount(name);
            if (user == null) {
                throw new EXistException("account '" + name + "' does not exist");
            }

            return toMap(user);
        });
    }

    List<Map<String, Object>> getAccounts() throws EXistException, PermissionDeniedException {
        final java.util.Collection<Account> users = factory.getBrokerPool().getSecurityManager().getUsers();
        final List<Map<String, Object>> result = new ArrayList<>();
        for (final Account user : users) {
            result.add(toMap(user));
        }
        return result;
    }

    private Map<String, Object> toMap(final Account account) {
        final Map<String, Object> result = new HashMap<>();
        result.put("uid", account.getId());
        result.put("name", account.getName());
        result.put("groups", Arrays.asList(account.getGroups()));

        final Group dg = account.getDefaultGroup();
        if (dg != null) {
            result.put("default-group-id", dg.getId());
            result.put("default-group-realmId", dg.getRealmId());
            result.put("default-group-name", dg.getName());
        }

        result.put("enabled", Boolean.toString(account.isEnabled()));
        result.put("umask", account.getUserMask());

        final Map<String, String> metadata = new HashMap<>();
        for (final SchemaType key : account.getMetadataKeys()) {
            metadata.put(key.getNamespace(), account.getMetadataValue(key));
        }
        result.put("metadata", metadata);
        return result;
    }

    List<String> getGroups() throws EXistException, PermissionDeniedException {
        final java.util.Collection<Group> groups = factory.getBrokerPool().getSecurityManager().getGroups();
        final List<String> v = new ArrayList<>(groups.size());
        for (final Group group : groups) {
            v.add(group.getName());
        }
        return v;
    }

    Map<String, Object> getGroup(final String name) throws EXistException, PermissionDeniedException {
        return rpc.withDb((broker, transaction) -> {
            final SecurityManager securityManager = factory.getBrokerPool().getSecurityManager();
            final Group group = securityManager.getGroup(name);
            if (group != null) {
                final Map<String, Object> map = new HashMap<>();
                map.put("id", group.getId());
                map.put("realmId", group.getRealmId());
                map.put("name", name);

                final List<Account> groupManagers = group.getManagers();
                final List<String> managers = new ArrayList<>(groupManagers.size());
                for (final Account groupManager : groupManagers) {
                    managers.add(groupManager.getName());
                }
                map.put("managers", managers);

                final Map<String, String> metadata = new HashMap<>();
                for (final SchemaType key : group.getMetadataKeys()) {
                    metadata.put(key.getNamespace(), group.getMetadataValue(key));
                }
                map.put("metadata", metadata);

                return map;
            }
            return null;
        });
    }

    void removeGroup(final String name) throws EXistException, PermissionDeniedException {
        rpc.withDb((broker, transaction) -> broker.getBrokerPool().getSecurityManager().deleteGroup(name));
    }

    boolean removeAccount(final String name) throws EXistException, PermissionDeniedException {
        final SecurityManager manager = factory.getBrokerPool().getSecurityManager();

        if (!manager.hasAdminPrivileges(user)) {
            throw new PermissionDeniedException("you are not allowed to remove users");
        }

        rpc.withDb((broker, transaction) -> manager.deleteAccount(name));

        return true;
    }

    boolean chgrp(final String resource, final String group) throws EXistException, PermissionDeniedException, URISyntaxException {
        final XmldbURI uri = XmldbURI.xmldbUriFor(resource);
        return rpc.withDb((broker, transaction) -> {
            PermissionFactory.chown(broker, transaction, uri, Optional.empty(), Optional.ofNullable(group));
            return true;
        });
    }

    boolean chown(final String resource, final String owner) throws EXistException, PermissionDeniedException, URISyntaxException {
        final XmldbURI uri = XmldbURI.xmldbUriFor(resource);
        return rpc.withDb((broker, transaction) -> {
            PermissionFactory.chown(broker, transaction, uri, Optional.ofNullable(owner), Optional.empty());
            return true;
        });
    }

    boolean chown(final String resource, final String owner, final String group) throws EXistException, PermissionDeniedException, URISyntaxException {
        final XmldbURI uri = XmldbURI.xmldbUriFor(resource);
        return rpc.withDb((broker, transaction) -> {
            PermissionFactory.chown(broker, transaction, uri, Optional.ofNullable(owner), Optional.ofNullable(group));
            return true;
        });
    }

    boolean setPermissions(final String resource, final int mode) throws EXistException, PermissionDeniedException, URISyntaxException {
        final XmldbURI uri = XmldbURI.xmldbUriFor(resource);
        return rpc.withDb((broker, transaction) -> {
            PermissionFactory.chmod(broker, transaction, uri, Optional.of(mode), Optional.empty());
            return true;
        });
    }

    boolean setPermissions(final String resource, final String mode) throws EXistException, PermissionDeniedException, URISyntaxException {
        final XmldbURI uri = XmldbURI.xmldbUriFor(resource);
        return rpc.withDb((broker, transaction) -> {
            PermissionFactory.chmod_str(broker, transaction, uri, Optional.ofNullable(mode), Optional.empty());
            return true;
        });
    }

    boolean setPermissions(final String resource, final String owner, final String group, final String mode) throws EXistException, PermissionDeniedException, URISyntaxException {
        final XmldbURI uri = XmldbURI.xmldbUriFor(resource);
        return rpc.withDb((broker, transaction) -> {
            PermissionFactory.chown(broker, transaction, uri, Optional.ofNullable(owner), Optional.ofNullable(group));
            PermissionFactory.chmod_str(broker, transaction, uri, Optional.ofNullable(mode), Optional.empty());
            return true;
        });
    }

    boolean setPermissions(final String resource, final String owner, final String group, final int mode) throws EXistException, PermissionDeniedException, URISyntaxException {
        final XmldbURI uri = XmldbURI.xmldbUriFor(resource);
        return rpc.withDb((broker, transaction) -> {
            PermissionFactory.chown(broker, transaction, uri, Optional.ofNullable(owner), Optional.ofNullable(group));
            PermissionFactory.chmod(broker, transaction, uri, Optional.of(mode), Optional.empty());
            return true;
        });
    }

    boolean setPermissions(final String resource, final String owner, final String group, final int mode, final List<ACEAider> aces) throws EXistException, PermissionDeniedException, URISyntaxException {
        final XmldbURI uri = XmldbURI.xmldbUriFor(resource);
        return rpc.withDb((broker, transaction) -> {
            PermissionFactory.chown(broker, transaction, uri, Optional.ofNullable(owner), Optional.ofNullable(group));
            PermissionFactory.chmod(broker, transaction, uri, Optional.of(mode), Optional.ofNullable(aces));
            return true;
        });
    }

    boolean addAccount(final String name, final String passwd, final String passwdDigest, final List<String> groups, final Boolean enabled, final Integer umask, final Map<String, String> metadata) throws EXistException, PermissionDeniedException {

        final SecurityManager manager = factory.getBrokerPool().getSecurityManager();

        if (manager.hasAccount(name)) {
            throw new PermissionDeniedException("Account '" + name + "' exist");
        }

        if (!manager.hasAdminPrivileges(user)) {
            throw new PermissionDeniedException("Account '" + user.getName() + "' not allowed to create new account");
        }

        final UserAider u = new UserAider(name);
        u.setEncodedPassword(emptyAsNull(passwd));
        u.setPasswordDigest(passwdDigest);

        for (final String g : groups) {
            if (!u.hasGroup(g)) {
                u.addGroup(g);
            }
        }

        applySettings(u, enabled, umask, metadata);

        rpc.withDb((broker, transaction) -> manager.addAccount(u));

        return true;
    }

    boolean updateAccount(final String name, final String passwd, final String passwdDigest, final List<String> groups) throws EXistException, PermissionDeniedException {
        return updateAccount(name, passwd, passwdDigest, groups, null, null, null);
    }

    boolean updateAccount(final String name, final String passwd, final String passwdDigest, final List<String> groups, final Boolean enabled, final Integer umask, final Map<String, String> metadata) throws EXistException, PermissionDeniedException {
        final UserAider account = new UserAider(name);
        account.setEncodedPassword(emptyAsNull(passwd));
        account.setPasswordDigest(passwdDigest);

        for (final String g : groups) {
            account.addGroup(g);
        }

        applySettings(account, enabled, umask, metadata);

        final SecurityManager manager = factory.getBrokerPool().getSecurityManager();
        rpc.withDb((broker, transaction) -> manager.updateAccount(account));
        return true;
    }

    private static String emptyAsNull(final String password) {
        return password.isEmpty() ? null : password;
    }

    private static void applySettings(final UserAider account, @Nullable final Boolean enabled, @Nullable final Integer umask,
            @Nullable final Map<String, String> metadata) {
        if (enabled != null) {
            account.setEnabled(enabled);
        }

        if (umask != null) {
            account.setUserMask(umask);
        }

        if (metadata != null) {
            metadata.forEach((namespace, value) -> setMetadata(account, namespace, value));
        }
    }

    boolean addGroup(final String name, final Map<String, String> metadata) throws EXistException, PermissionDeniedException {

        final SecurityManager manager = factory.getBrokerPool().getSecurityManager();

        if (!manager.hasGroup(name)) {

            if (!manager.hasAdminPrivileges(user)) {
                throw new PermissionDeniedException("Not allowed to create group");
            }

            final Group role = new GroupAider(name);

            for (final Map.Entry<String, String> m : metadata.entrySet()) {
                if (AXSchemaType.valueOfNamespace(m.getKey()) != null) {
                    role.setMetadataValue(AXSchemaType.valueOfNamespace(m.getKey()), m.getValue());
                } else if (EXistSchemaType.valueOfNamespace(m.getKey()) != null) {
                    role.setMetadataValue(EXistSchemaType.valueOfNamespace(m.getKey()), m.getValue());
                }
            }

            rpc.withDb((broker, transaction) -> manager.addGroup(broker, role));

            return true;
        }

        return false;
    }

    boolean setUserPrimaryGroup(final String username, final String groupName) throws EXistException, PermissionDeniedException {
        final SecurityManager manager = factory.getBrokerPool().getSecurityManager();

        if (!manager.hasGroup(groupName)) {
            throw new EXistException("Group '" + groupName + "' does not exist!");
        }

        if (!manager.hasAdminPrivileges(user)) {
            throw new PermissionDeniedException("Not allowed to modify user");
        }


        rpc.withDb((broker, transaction) -> {
            final Account account = manager.getAccount(username);
            final Group group = manager.getGroup(groupName);
            account.setPrimaryGroup(group);
            manager.updateAccount(account);
            return null;
        });
        return true;
    }

    boolean updateGroup(final String name, final List<String> managers, final Map<String, String> metadata) throws EXistException, PermissionDeniedException {

        final SecurityManager manager = factory.getBrokerPool().getSecurityManager();

        if (manager.hasGroup(name)) {

            final GroupAider group = new GroupAider(name);

            for (final String groupManager : managers) {
                group.addManager(new UserAider(groupManager));
            }

            if (metadata != null) {
                for (final Map.Entry<String, String> m : metadata.entrySet()) {
                    if (AXSchemaType.valueOfNamespace(m.getKey()) != null) {
                        group.setMetadataValue(AXSchemaType.valueOfNamespace(m.getKey()), m.getValue());
                    } else if (EXistSchemaType.valueOfNamespace(m.getKey()) != null) {
                        group.setMetadataValue(EXistSchemaType.valueOfNamespace(m.getKey()), m.getValue());
                    }
                }
            }

            rpc.withDb((broker, transaction) -> manager.updateGroup(group));
            return true;

        } else {
            return false;
        }
    }

    List<String> getGroupMembers(final String groupName) throws EXistException, PermissionDeniedException {
        return rpc.withDb((broker, transaction) -> broker.getBrokerPool().getSecurityManager().findAllGroupMembers(groupName));
    }

    void addAccountToGroup(final String accountName, final String groupName) throws EXistException, PermissionDeniedException {
        rpc.withDb((broker, transaction) -> {
            final SecurityManager sm = broker.getBrokerPool().getSecurityManager();
            final Account account = sm.getAccount(accountName);
            account.addGroup(groupName);
            sm.updateAccount(account);
            return null;
        });
    }

    void addGroupManager(final String manager, final String groupName) throws EXistException, PermissionDeniedException {
        rpc.withDb((broker, transaction) -> {
            final SecurityManager sm = broker.getBrokerPool().getSecurityManager();
            final Account account = sm.getAccount(manager);
            final Group group = sm.getGroup(groupName);
            group.addManager(account);
            sm.updateGroup(group);

            return null;
        });
    }

    void removeGroupManager(final String groupName, final String manager) throws EXistException, PermissionDeniedException {
        rpc.withDb((broker, transaction) -> {
            final SecurityManager sm = broker.getBrokerPool().getSecurityManager();
            final Group group = sm.getGroup(groupName);
            final Account account = sm.getAccount(manager);

            group.removeManager(account);
            sm.updateGroup(group);

            return null;
        });
    }

    void removeGroupMember(final String group, final String member) throws EXistException, PermissionDeniedException {
        rpc.withDb((broker, transaction) -> {
            final SecurityManager sm = broker.getBrokerPool().getSecurityManager();

            final Account account = sm.getAccount(member);
            account.remGroup(group);
            sm.updateAccount(account);

            return null;
        });
    }

    /**
     * Added by {Marco.Tampucci, Massimo.Martinelli} @isti.cnr.it
     * <p>
     * modified by Chris Tomlinson based on above updateAccount - it appears
     * that this code can rely on the SecurityManager to enforce policy about
     * whether user is or is not permitted to update the Account with name.
     * <p>
     * This is called via RemoteUserManagementService.addUserGroup(Account)
     *
     * @param name user name to update
     * @param groups list of groups the user is added to
     * @return true, if action succeeded
     */
    boolean updateAccount(final String name, final List<String> groups) {
        try {
            return rpc.withDb((broker, transaction) -> {
                final SecurityManager manager = broker.getBrokerPool().getSecurityManager();

                Account u;

                if (!manager.hasAccount(name)) {
                    u = new UserAider(name);
                } else {
                    u = manager.getAccount(name);
                }

                for (final String g : groups) {
                    if (!u.hasGroup(g)) {
                        u.addGroup(g);
                    }
                }

                return manager.updateAccount(u);

            });
        } catch (final EXistException | PermissionDeniedException e) {
            if(LOG.isDebugEnabled()) {
                LOG.debug("addUserGroup encountered error", e);
            }
            return false;
        }
    }

    /**
     * Added by {Marco.Tampucci, Massimo.Martinelli} @isti.cnr.it
     * <p>
     * modified by Chris Tomlinson based on above updateAccount - it appears
     * that this code can rely on the SecurityManager to enforce policy about
     * whether user is or is not permitted to update the Account with name.
     * <p>
     * This is called via RemoteUserManagementService.removeGroup(Account,
     * String)
     *
     * @param name username to update
     * @param groups a list of groups
     * @param rgroup the user will be removed from this group
     * @return true, if the action succeeded
     */
    boolean updateAccount(final String name, final List<String> groups, final String rgroup) {

        try {
            return rpc.withDb((broker, transaction) -> {
                final SecurityManager manager = broker.getBrokerPool().getSecurityManager();

                final Account u = manager.getAccount(name);

                for (final String g : groups) {
                    if (g.equals(rgroup)) {
                        u.remGroup(g);
                    }
                }

                return manager.updateAccount(u);
            });

        } catch (final EXistException | PermissionDeniedException ex) {
            if(LOG.isDebugEnabled()) {
                LOG.debug("removeGroup encountered error", ex);
            }
            return false;
        }
    }

    boolean lockResource(final String documentPath, final String userName) throws EXistException, PermissionDeniedException, URISyntaxException {
        return lockResource(XmldbURI.xmldbUriFor(documentPath), userName);
    }

    private boolean lockResource(final XmldbURI docURI, final String userName) throws EXistException, PermissionDeniedException {
        return rpc.<Boolean>writeDocument(docURI).apply((document, broker, transaction) -> {
            //TODO : register the lock within the transaction ?
            if (!document.getPermissions().validate(user, Permission.WRITE)) {
                throw new PermissionDeniedException("User is not allowed to lock resource " + docURI);
            }
            final SecurityManager manager = factory.getBrokerPool().getSecurityManager();
            if (!(userName.equals(user.getName()) || manager.hasAdminPrivileges(user))) {
                throw new PermissionDeniedException("User " + user.getName() + " is not allowed "
                        + "to lock the resource for user " + userName);
            }
            final Account lockOwner = document.getUserLock();
            if (lockOwner != null && (!lockOwner.equals(user)) && (!manager.hasAdminPrivileges(user))) {
                throw new PermissionDeniedException("Resource is already locked by user "
                        + lockOwner.getName());
            }
            document.setUserLock(user);
            broker.storeXMLResource(transaction, document);
            return true;
        });
    }

    String hasUserLock(final String documentPath) throws URISyntaxException, EXistException, PermissionDeniedException {
        return hasUserLock(XmldbURI.xmldbUriFor(documentPath));
    }

    private String hasUserLock(final XmldbURI docURI) throws EXistException, PermissionDeniedException {
        return rpc.<String>readDocument(docURI).apply((document, broker, transaction) -> {
            if (!document.getPermissions().validate(user, Permission.READ)) {
                throw new PermissionDeniedException("Insufficient privileges to read resource");
            }
            final Account u = document.getUserLock();
            return u == null ? "" : u.getName();
        });
    }

    boolean unlockResource(final String documentPath) throws URISyntaxException, EXistException, PermissionDeniedException {
        return unlockResource(XmldbURI.xmldbUriFor(documentPath));
    }

    private boolean unlockResource(final XmldbURI docURI) throws EXistException, PermissionDeniedException {
        return rpc.<Boolean>writeDocument(docURI).apply((document, broker, transaction) -> {
            if (!document.getPermissions().validate(user, Permission.WRITE)) {
                throw new PermissionDeniedException("User is not allowed to lock resource " + docURI);
            }
            final SecurityManager manager = factory.getBrokerPool().getSecurityManager();
            final Account lockOwner = document.getUserLock();
            if (lockOwner != null && (!lockOwner.equals(user)) && (!manager.hasAdminPrivileges(user))) {
                throw new PermissionDeniedException("Resource is already locked by user "
                        + lockOwner.getName());
            }
            document.setUserLock(null);
            broker.storeXMLResource(transaction, document);
            return true;
        });
    }

    static List<ACEAider> getACEs(final Permission perm) {
        final List<ACEAider> aces = new ArrayList<>();
        final ACLPermission aclPermission = (ACLPermission) perm;
        for (int i = 0; i < aclPermission.getACECount(); i++) {
            aces.add(new ACEAider(aclPermission.getACEAccessType(i), aclPermission.getACETarget(i), aclPermission.getACEWho(i), aclPermission.getACEMode(i)));
        }
        return aces;
    }

    private static void setMetadata(final UserAider account, final String namespace, final String value) {
        if (AXSchemaType.valueOfNamespace(namespace) != null) {
            account.setMetadataValue(AXSchemaType.valueOfNamespace(namespace), value);
        } else if (EXistSchemaType.valueOfNamespace(namespace) != null) {
            account.setMetadataValue(EXistSchemaType.valueOfNamespace(namespace), value);
        }
    }
}
