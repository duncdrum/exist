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

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import org.apache.commons.io.IOUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.exist.util.Compressor;
import org.xml.sax.InputSource;
import org.xmldb.api.base.ErrorCodes;
import org.xmldb.api.base.Resource;
import org.xmldb.api.base.XMLDBException;

import static org.xmldb.api.base.ResourceType.XML_RESOURCE;

/**
 * Stores a resource that is too large, or of unknown length, to send in one request: the bytes go to a temporary file
 * on the server in chunks, which the server then parses.
 */
final class RemoteUpload {

    private static final Logger LOG = LogManager.getLogger(RemoteUpload.class);

    private final RemoteCollection collection;

    RemoteUpload(final RemoteCollection collection) {
        this.collection = collection;
    }

    void store(final Resource res) throws XMLDBException {
        final UploadSource source = openForUpload(res);
        try {
            parseUploaded(res, upload(source.stream(), uploadChunkSize(res)));
        } catch (final IOException e) {
            throw new XMLDBException(ErrorCodes.INVALID_RESOURCE, "failed to read resource from " + source.description(), e);
        } finally {
            source.release();
        }
    }

    /** The bytes to upload, where they come from for error messages, and whose stream it is. */
    private record UploadSource(InputStream stream, String description, boolean callersStream) {

        /** Closes a stream opened for the upload. A caller's stream is left open, and rewound if it can be. */
        private void release() {
            if (!callersStream) {
                IOUtils.closeQuietly(stream, e -> LOG.warn(e.getMessage(), e));
            } else if (stream.markSupported()) {
                try {
                    stream.reset();
                } catch (final IOException e) {
                    LOG.debug(e.getMessage(), e);
                }
            }
        }
    }

    private static UploadSource openForUpload(final Resource res) throws XMLDBException {
        return switch (res) {
            case RemoteBinaryResource binary ->
                    new UploadSource(binary.getStreamContent(), binary.getStreamSymbolicPath(), false);
            // the bytes as they are: decoding them here would lose the encoding the document declares
            case RemoteXMLResource xml ->
                    new UploadSource(xml.getStreamContent(), "<unknown>", xml.getExtendedContent() instanceof InputSource);
            default -> throw new XMLDBException(ErrorCodes.UNKNOWN_RESOURCE_TYPE, "Unknown resource type: " + res.getClass().getName());
        };
    }

    private static int uploadChunkSize(final Resource res) throws XMLDBException {
        if (!(res instanceof ExtendedResource extended)) {
            return RemoteCollection.MAX_UPLOAD_CHUNK;
        }
        final long length = res instanceof AbstractRemoteResource remote ? remote.getContentLength() : extended.getStreamLength();
        return length == -1 ? RemoteCollection.MAX_UPLOAD_CHUNK : (int) Math.min(length, RemoteCollection.MAX_UPLOAD_CHUNK);
    }

    /** Sends the stream to a temporary file on the server and returns that file's handle. */
    private String upload(final InputStream stream, final int chunkSize) throws IOException, XMLDBException {
        final byte[] chunk = new byte[chunkSize];
        String handle = null;
        if (chunk.length > 0) {
            int len;
            while ((len = stream.read(chunk)) > -1) {
                handle = uploadChunk(handle, chunk, len);
            }
        }
        // a stream of zero length still needs a handle
        return handle == null ? uploadChunk(null, new byte[0], 0) : handle;
    }

    private String uploadChunk(final String handle, final byte[] chunk, final int len) throws IOException, XMLDBException {
        final List<Object> params = new ArrayList<>();
        if (handle != null) {
            params.add(handle);
        }
        // below 256 bytes the compression framing overhead results in a larger chunk
        final boolean compress = len >= 256;
        params.add(compress ? Compressor.compress(chunk, len) : chunk);
        params.add(len);
        return (String) collection.execute(compress ? "uploadCompressed" : "upload", params);
    }

    private void parseUploaded(final Resource res, final String handle) throws XMLDBException {
        final List<Object> params = new ArrayList<>();
        params.add(handle);
        try {
            params.add(collection.getPathURI().append(XmldbURI.xmldbUriFor(res.getId())).toString());
        } catch (final URISyntaxException e) {
            throw new XMLDBException(ErrorCodes.INVALID_URI, e);
        }
        params.add(Boolean.TRUE);
        if (res instanceof EXistResource resource) {
            params.add(resource.getMimeType());
            RemoteCollection.addTimes(params, resource);
        }
        final List<Object> paramsEx = new ArrayList<>(params);
        if (res instanceof EXistResource) {
            // parseLocalExt takes one argument more, after the MIME type
            paramsEx.add(4, XML_RESOURCE.equals(res.getResourceType()));
        }
        try {
            collection.execute("parseLocalExt", paramsEx);
        } catch (final XMLDBException e) {
            // Identifying old versions
            final String message = e.getCause().getMessage();
            if (!message.contains("No such handler") && !message.contains("No method matching")) {
                throw e;
            }
            collection.execute("parseLocal", params);
        }
    }
}
