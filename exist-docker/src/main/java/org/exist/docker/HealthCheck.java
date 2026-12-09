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
package org.exist.docker;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/**
 * Lightweight container-local HTTP healthcheck for the eXist-db images.
 *
 * Replaces {@code org.exist.start.Main client --user guest}, which fails when
 * RpcServlet useDefaultUser=false and spawns a full JVM inheriting
 * JAVA_TOOL_OPTIONS (-XX:MaxRAMPercentage=75.0) every 30s.
 *
 * Probes JMXServlet (/exist/status?c=instances) over container-internal
 * 127.0.0.1 (JMXServlet denies non-loopback requests with 403), requiring no
 * credentials and no XQuery evaluation, and verifies both HTTP 2xx and
 * OPERATIONAL status.
 */
public final class HealthCheck {

    private static final String DEFAULT_URL =
        "http://127.0.0.1:8080/exist/status?c=instances";

    private static final String EXPECTED_STATUS =
        "<jmx:Status>OPERATIONAL</jmx:Status>";

    private static final int TIMEOUT_MS = 3000;

    private HealthCheck() {
    }

    public static void main(final String[] args) throws Exception {
        final String target = args.length > 0 ? args[0] : DEFAULT_URL;
        final HttpURLConnection conn = (HttpURLConnection)
            URI.create(target).toURL().openConnection();
        conn.setRequestMethod("GET");
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(TIMEOUT_MS);
        conn.setReadTimeout(TIMEOUT_MS);
        try {
            final int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                System.err.println(
                    "Unhealthy HTTP " + code + " from " + target);
                System.exit(1);
            }
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] buf = new byte[4096];
            try (InputStream in = conn.getInputStream()) {
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
            }
            final String body = new String(out.toByteArray(), StandardCharsets.UTF_8);
            if (!body.contains(EXPECTED_STATUS)) {
                System.err.println("Unhealthy database status from " + target);
                System.exit(1);
            }
        } finally {
            conn.disconnect();
        }
    }
}
