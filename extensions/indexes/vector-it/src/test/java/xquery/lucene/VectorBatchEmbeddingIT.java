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
package xquery.lucene;

import org.exist.vector.VectorEmbeddingProvider;
import org.exist.vector.VectorEmbeddingService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Texts embedded as a batch get the vectors they get one at a time, in their order. Run with:
 * <pre>
 *   mvn verify -pl extensions/indexes/vector-it -Ponnx-model
 * </pre>
 */
@SuppressWarnings("PMD.ClassNamingConventions") // Failsafe runs the classes named *IT
@RequiresOnnxModel
public class VectorBatchEmbeddingIT {

    private static final String MODEL = "all-MiniLM-L6-v2";
    private static final Path MODEL_PATH = Path.of(OnnxModelCondition.MODEL_PATH);
    /** Batched matrix products may differ from single ones in the last bits. */
    private static final double MIN_COSINE = 0.99999;

    private static VectorEmbeddingProvider provider;

    @BeforeAll
    static void loadModel() {
        provider = VectorEmbeddingService.getInstance().getProviderByPath(MODEL + "-384", MODEL_PATH, 384);
        assertNotNull(provider);
    }

    @Test
    void aBatchGivesTheVectorsOfOneAtATime() {
        // more texts than one batch holds, of different lengths, one longer than the model reads
        final List<String> texts = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            texts.add("Telegram " + i + " from the Embassy on the negotiations " + "of the treaty ".repeat(i * 3));
        }
        final List<float[]> batch = provider.embedAll(texts);
        assertEquals(texts.size(), batch.size());
        for (int i = 0; i < texts.size(); i++) {
            final float[] single = provider.embed(texts.get(i));
            assertNotNull(batch.get(i), "text " + i);
            assertTrue(cosine(single, batch.get(i)) >= MIN_COSINE, "text " + i + ": " + cosine(single, batch.get(i)));
        }
    }

    @Test
    void blankTextsKeepTheirPlaces() {
        final List<float[]> vectors = provider.embedAll(List.of("treaty", "", "   ", "embassy"), true);
        assertEquals(4, vectors.size());
        assertTrue(cosine(provider.embed("treaty"), vectors.get(0)) >= MIN_COSINE);
        assertNull(vectors.get(1));
        assertNull(vectors.get(2));
        assertTrue(cosine(provider.embed("embassy"), vectors.get(3)) >= MIN_COSINE);
    }

    @Test
    void aNullTextGetsNull() {
        final List<float[]> vectors = provider.embedAll(Arrays.asList("treaty", null));
        assertTrue(cosine(provider.embed("treaty"), vectors.get(0)) >= MIN_COSINE);
        assertNull(vectors.get(1));
    }

    @Test
    void noTextsGiveNoVectors() {
        assertEquals(0, provider.embedAll(List.of()).size());
    }

    private static double cosine(final float[] a, final float[] b) {
        double dot = 0;
        double na = 0;
        double nb = 0;
        for (int d = 0; d < a.length; d++) {
            dot += a[d] * b[d];
            na += a[d] * a[d];
            nb += b[d] * b[d];
        }
        return dot / Math.sqrt(na * nb);
    }
}
