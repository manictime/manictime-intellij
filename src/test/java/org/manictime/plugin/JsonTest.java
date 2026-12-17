package org.manictime.plugin;

import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class JsonTest {
    @Test
    public void escapesStrings() {
        assertEquals("\"C:\\\\Users\\\\a \\\"b\\\"\\n\\u0001\"", Json.quote("C:\\Users\\a \"b\"\n\u0001"));
        assertEquals("null", Json.quote(null));
    }

    @Test
    public void readsWhatItWrites() {
        String text = "C:\\Users\\\u010d\\\"x\"\t.java";

        assertEquals(text, Json.parseObject("{\"Document\":" + Json.quote(text) + "}").get("Document"));
    }

    @Test
    public void readsTheValuesOfAnObject() {
        Map<String, Object> object = Json.parseObject(
                " { \"a\" : \"x\\u002By\\/z\", \"b\": 12, \"c\": true, \"d\": null, \"e\": false } ");

        assertEquals("x+y/z", object.get("a"));
        assertEquals("12", object.get("b"));
        assertEquals(Boolean.TRUE, object.get("c"));
        assertNull(object.get("d"));
        assertEquals(Boolean.FALSE, object.get("e"));
        assertEquals(Map.of(), Json.parseObject("{}"));
    }

    @Test
    public void refusesTextThatIsNotAFlatObject() {
        assertNull(Json.parseObject(""));
        assertNull(Json.parseObject("[]"));
        assertNull(Json.parseObject("{\"a\":{}}"));
        assertNull(Json.parseObject("{\"a\":\"b\"} x"));
        assertNull(Json.parseObject("{\"a\":\"b\""));
        assertNull(Json.parseObject("{\"a\":\"\\uXYZW\"}"));
        assertNull(Json.parseObject("{\"a\":\"\\q\"}"));
    }
}
