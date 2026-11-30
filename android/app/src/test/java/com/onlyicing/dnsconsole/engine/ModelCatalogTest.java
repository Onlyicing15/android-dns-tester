package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

/**
 * The model browser renders whatever OpenRouter returns; these tests pin the
 * parsing contract so pricing and provider labels always come from the payload.
 * Runs under Robolectric so org.json is a real implementation, not a stub.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ModelCatalogTest {

    private static final String SAMPLE = "{\"data\":["
            + "{\"id\":\"google/gemini-2.0-flash-exp:free\",\"name\":\"Gemini 2.0 Flash\","
            + "\"context_length\":1048576,\"pricing\":{\"prompt\":\"0\",\"completion\":\"0\"}},"
            + "{\"id\":\"openai/gpt-4o-mini\",\"name\":\"GPT-4o mini\","
            + "\"context_length\":128000,\"pricing\":{\"prompt\":\"0.00000015\",\"completion\":\"0.0000006\"}}"
            + "]}";

    @Test
    public void parsesProviderContextAndPerMillionPricing() {
        List<ModelCatalog.Model> models = ModelCatalog.parseModels(SAMPLE);
        assertEquals(2, models.size());

        ModelCatalog.Model free = models.get(0);
        assertTrue(free.free);
        assertEquals("google", free.provider);
        assertEquals(1048576, free.contextLength);
        assertEquals("free", free.priceLabel());
        assertEquals("1.0M ctx", free.contextLabel());

        ModelCatalog.Model paid = models.get(1);
        assertFalse(paid.free);
        assertEquals("openai", paid.provider);
        assertEquals(0.15, paid.promptPerMillion, 0.0001);
        assertEquals(0.6, paid.completionPerMillion, 0.0001);
        assertTrue(paid.priceLabel().contains("in"));
    }

    @Test
    public void bareArrayAndDataEnvelopeBothParse() {
        String row = "{\"id\":\"meta/llama:free\",\"name\":\"Llama\",\"context_length\":8192,"
                + "\"pricing\":{\"prompt\":\"0\",\"completion\":\"0\"}}";
        assertEquals(1, ModelCatalog.parseModels("[" + row + "]").size());
        assertEquals(1, ModelCatalog.parseModels("{\"data\":[" + row + "]}").size());
    }

    @Test
    public void malformedOrEmptyPayloadYieldsNothing() {
        assertTrue(ModelCatalog.parseModels(null).isEmpty());
        assertTrue(ModelCatalog.parseModels("").isEmpty());
        assertTrue(ModelCatalog.parseModels("not json").isEmpty());
        assertTrue(ModelCatalog.parseModels("{\"data\":[{]}").isEmpty());
    }

    @Test
    public void entriesWithoutAnIdAreSkipped() {
        String raw = "{\"data\":[{\"name\":\"No id\"},"
                + "{\"id\":\"x/y\",\"name\":\"Real\",\"pricing\":{\"prompt\":\"0\",\"completion\":\"0\"}}]}";
        List<ModelCatalog.Model> models = ModelCatalog.parseModels(raw);
        assertEquals(1, models.size());
        assertEquals("x/y", models.get(0).id);
    }
}
