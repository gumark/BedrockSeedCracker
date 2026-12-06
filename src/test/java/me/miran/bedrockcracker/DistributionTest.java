package me.miran.bedrockcracker;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

class DistributionTest {
    @Test
    void distributionIncludesBothCrackingKernelsButNoBenchmarkResources() throws Exception {
        try (ZipFile jar = new ZipFile(System.getProperty("bedrockcracker.jar"))) {
            assertNotNull(jar.getEntry("assets/bedrockcracker/cracking.cl"));
            assertNotNull(jar.getEntry("assets/bedrockcracker/roof-filter.cl"));
            assertNull(jar.getEntry("nether-reference.cl"));
            assertNull(jar.getEntry("me/miran/bedrockcracker/cracker/nether/FullNetherBenchmark.class"));
        }
    }

    @Test
    void declaredIconExistsInDistribution() throws Exception {
        try (ZipFile jar = new ZipFile(System.getProperty("bedrockcracker.jar"))) {
            var metadata = JsonParser.parseReader(new InputStreamReader(jar.getInputStream(jar.getEntry("fabric.mod.json")),
                    StandardCharsets.UTF_8)).getAsJsonObject();
            String icon = metadata.get("icon").getAsString();
            assertNotNull(jar.getEntry(icon), "Missing declared icon: " + icon);
        }
    }

    @Test
    void fabricDistributionIncludesJoclClassesAndNativeLibrary() throws Exception {
        try (ZipFile jar = new ZipFile(System.getProperty("bedrockcracker.jar"))) {
            var metadata = JsonParser.parseReader(new InputStreamReader(jar.getInputStream(jar.getEntry("fabric.mod.json")),
                    StandardCharsets.UTF_8)).getAsJsonObject();
            assertTrue(metadata.has("jars"), "Fabric must load the bundled JOCL dependency via jar-in-jar metadata");
            boolean foundClasses = false;
            boolean foundNative = false;
            for (var element : metadata.getAsJsonArray("jars")) {
                String path = element.getAsJsonObject().get("file").getAsString();
                var entry = jar.getEntry(path);
                assertNotNull(entry, "Missing declared nested jar: " + path);
                try (ZipInputStream nested = new ZipInputStream(jar.getInputStream(entry))) {
                    for (var item = nested.getNextEntry(); item != null; item = nested.getNextEntry()) {
                        foundClasses |= item.getName().equals("org/jocl/CL.class");
                        foundNative |= item.getName().contains("JOCL") && item.getName().endsWith(".dll");
                    }
                }
            }
            assertTrue(foundClasses, "JOCL classes must be available outside the development classpath");
            assertTrue(foundNative, "JOCL native Windows library must be preserved");
        }
    }
}
