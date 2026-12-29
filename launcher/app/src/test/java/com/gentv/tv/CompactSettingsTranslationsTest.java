package com.gentv.tv;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.Map;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;

public class CompactSettingsTranslationsTest {
    @Test public void eachLocaleSuppliesTheNewCompactSettingsLabels() throws Exception {
        File root = new File("src/main/res");
        File[] locales = root.listFiles(file -> file.isDirectory() && file.getName().startsWith("values-")
                && !file.getName().matches("values-v[0-9]+"));
        assertNotNull(locales);
        DocumentBuilder builder = DocumentBuilderFactory.newInstance().newDocumentBuilder();
        Map<String, String> english = strings(builder, new File(root, "values"));
        for (File locale : locales) {
            Map<String, String> translated = strings(builder, locale);
            for (String key : new String[]{"key_mapping_device_service", "key_mapping_rules",
                    "key_mapping_profile_label", "key_mapping_access_service", "key_mapping_status_on",
                    "key_mapping_status_off", "key_mapping_status_setup", "key_mapping_add", "settings_key_name",
                    "settings_key_global_label", "settings_key_global_service", "settings_key_global_state",
                    "key_mapping_service_first", "settings_status_enabled", "watchdog_default_set"}) {
                String name = locale.getName() + "/" + key;
                String value = translated.get(key);
                assertNotNull(name, value);
                if (value.startsWith("@string/")) value = translated.get(value.substring(8));
                assertNotNull(name, value);
                assertFalse(name, value.isEmpty());
                assertNotEquals(name, english.get(key), value);
            }
            String addAction = translated.get("key_mapping_add_action");
            assertNotNull(locale.getName(), addAction);
            assertEquals(locale.getName(), "+ %1$s", Normalizer.normalize(addAction, Normalizer.Form.NFKC));
        }
    }

    @Test public void completedLocalesTranslateTheGuardFallbackAndDefaultHomeBanner() throws Exception {
        File root = new File("src/main/res");
        DocumentBuilder builder = DocumentBuilderFactory.newInstance().newDocumentBuilder();
        Map<String, String> english = strings(builder, new File(root, "values"));
        for (String key : new String[]{"watchdog_fallback_section", "watchdog_default_ready"}) {
            assertNotNull(key, english.get(key));
            for (String qualifier : new String[]{"zh-rCN", "zh-rTW", "es", "fr", "de", "it", "pt", "pt-rPT"}) {
                String value = strings(builder, new File(root, "values-" + qualifier)).get(key);
                String name = qualifier + "/" + key;
                assertNotNull(name, value);
                assertFalse(name, value.isEmpty());
                assertNotEquals(name, english.get(key), value);
            }
        }
    }

    private static Map<String, String> strings(DocumentBuilder builder, File directory) throws Exception {
        File[] resources = directory.listFiles((dir, name) -> name.endsWith(".xml"));
        assertNotNull(resources);
        Map<String, String> strings = new HashMap<>();
        for (File resource : resources) {
            NodeList elements = builder.parse(resource).getElementsByTagName("string");
            for (int i = 0; i < elements.getLength(); i++) {
                Element string = (Element) elements.item(i);
                strings.put(string.getAttribute("name"), string.getTextContent().trim());
            }
        }
        return strings;
    }
}
