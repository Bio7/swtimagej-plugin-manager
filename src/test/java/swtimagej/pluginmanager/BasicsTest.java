// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class BasicsTest {

	@Test
	void jsonRoundTrip() throws IOException {

		String text = "{\"a\": [1, 2.5, true, null, \"x\\\"y\\n\\u00e9\"], \"b\": {}}";
		Map<String, Object> o = Json.asObject(Json.parse(text), "test");
		List<Object> a = Json.asArray(o.get("a"), "a");
		assertEquals(1L, a.get(0));
		assertEquals(2.5, a.get(1));
		assertEquals(Boolean.TRUE, a.get(2));
		assertNull(a.get(3));
		assertEquals("x\"y\né", a.get(4));
		assertEquals(o, Json.parse(Json.write(o)));
		assertThrows(IOException.class, () -> Json.parse("{\"a\": }"));
		assertThrows(IOException.class, () -> Json.parse("[1, 2] x"));
		assertThrows(IOException.class, () -> Json.parse("\"open"));
	}

	@Test
	void versions() {

		assertTrue(Versions.compare("v1.10.0", "1.9.9") > 0);
		assertTrue(Versions.compare("1.0.1", "v1.0.0") > 0);
		assertEquals(0, Versions.compare("1.0", "1.0.0"));
		assertTrue(Versions.compare("1.0.0", "1.0.0-SNAPSHOT") > 0);
		assertTrue(Versions.compare("1.0.0-beta.2", "1.0.0-beta.1") > 0);
		assertEquals(0, Versions.compare("1.0.0+build5", "1.0.0"));
		assertTrue(Versions.isNewer("0.1.0", "0.1.0-SNAPSHOT"));
		assertTrue(Versions.isNewer("1.0", null));
		assertTrue(!Versions.isNewer(null, "1.0"));
		// tags like "v.2.4.4.1" (LLM Assistant)
		assertEquals("2.4.4.1", Versions.normalize("v.2.4.4.1"));
		assertEquals("2.4.4.1", Versions.normalize("v-2.4.4.1"));
		assertTrue(Versions.compare("v.2.4.10", "v.2.4.4.1") > 0);
		assertEquals("version", Versions.normalize("version"));
		// name and version of a plugin added by a direct link
		assertEquals("0.2.1", Source.versionInName("swtimagej-zarr-0.2.1.zip"));
		assertEquals("swtimagej-zarr", Source.baseName("swtimagej-zarr-0.2.1.zip"));
		assertEquals("1.0-SNAPSHOT", Source.versionInName("My_Plugin-1.0-SNAPSHOT.jar"));
		assertEquals("My_Plugin", Source.baseName("My_Plugin-1.0-SNAPSHOT.jar"));
		assertEquals("2.4.4.1", Source.versionInName("tool_v2.4.4.1.jar"));
		assertEquals(null, Source.versionInName("LLM_Assistant.jar"));
		assertEquals("LLM_Assistant", Source.baseName("LLM_Assistant.jar"));
		assertEquals(null, Source.versionInName("Plugin_2.jar"), "a single number is no version");
	}

	@Test
	void repositoryUrls() throws IOException {

		Source gh = Source.fromLocation("https://github.com/Bio7/swtimagej-gpu", null);
		assertEquals(Source.Type.GITHUB, gh.type);
		assertEquals("Bio7/swtimagej-gpu", gh.path);
		assertNull(gh.tag);

		Source tagged = Source.fromLocation("https://github.com/Bio7/swtimagej-gpu/releases/tag/v1.0.0", "GPU_*.jar");
		assertEquals("Bio7/swtimagej-gpu", tagged.path);
		assertEquals("v1.0.0", tagged.tag);
		assertEquals("GPU_*.jar", tagged.assets);

		Source tree = Source.fromLocation("https://github.com/owner/repo.git", null);
		assertEquals("owner/repo", tree.path);

		Source gl = Source.fromLocation("https://gitlab.com/group/sub/project/-/releases/v2.0", null);
		assertEquals(Source.Type.GITLAB, gl.type);
		assertEquals("group/sub/project", gl.path);
		assertEquals("v2.0", gl.tag);

		Source selfHosted = Source.fromLocation("https://git.example.org/group/project/-/tree/main", null);
		assertEquals(Source.Type.GITLAB, selfHosted.type);
		assertEquals("git.example.org", selfHosted.host);

		Source cb = Source.fromLocation("https://codeberg.org/owner/repo/releases/tag/v3", null);
		assertEquals(Source.Type.GITEA, cb.type);
		assertEquals("owner/repo", cb.path);
		assertEquals("v3", cb.tag);

		Source unknown = Source.fromLocation("https://git.example.org/owner/repo", null);
		assertEquals(Source.Type.AUTO, unknown.type);

		Source file = Source.fromLocation("https://example.org/downloads/My_Plugin.jar", null);
		assertEquals(Source.Type.URL, file.type);
		assertEquals("My_Plugin.jar", file.files.get(0).name());

		assertThrows(IOException.class, () -> Source.fromLocation("http://github.com/owner/repo", null));
		assertThrows(IOException.class, () -> Source.fromLocation("https://github.com/owner", null));
		assertThrows(IOException.class, () -> Source.fromLocation("https://github.com/../etc", null));
	}

	@Test
	void sourceJsonRoundTrip() throws IOException {

		Source s = Source.fromJson(Json.asObject(Json.parse("{\"type\":\"github\",\"repo\":\"Bio7/swtimagej-gpu\",\"asset\":\"GPU_Plugins*.jar\",\"folder\":\"GPU\"}"), "s"));
		assertEquals("github.com", s.host);
		Source back = Source.fromJson(s.toJson());
		assertEquals(s.key(), back.key());
		assertEquals("GPU", back.folder);
		assertThrows(IOException.class, () -> Source.fromJson(Json.asObject(Json.parse("{\"type\":\"github\",\"repo\":\"a/b\",\"folder\":\"../x\"}"), "s")));
		assertThrows(IOException.class, () -> Source.fromJson(Json.asObject(Json.parse("{\"type\":\"svn\",\"repo\":\"a/b\"}"), "s")));
	}

	@Test
	void assetSelection() {

		List<Release.Asset> assets = List.of(asset("My_Plugin-1.0.jar"), asset("My_Plugin-1.0-sources.jar"), asset("lib.jar"), asset("README.txt"), asset("my-plugin-1.0-src.zip"), asset("my-plugin-1.0-sources.zip"), asset("Tool.ijm"), asset("my-plugin-1.0.zip"));
		List<String> byDefault = ReleaseResolver.select(assets, null).stream().map(Release.Asset::name).toList();
		// zips are selected, and installed only if they hold a plugins folder (see InstallerTest)
		assertEquals(List.of("My_Plugin-1.0.jar", "lib.jar", "Tool.ijm", "my-plugin-1.0.zip"), byDefault);
		List<String> pattern = ReleaseResolver.select(assets, "My_Plugin*.jar").stream().map(Release.Asset::name).toList();
		assertEquals(List.of("My_Plugin-1.0.jar", "My_Plugin-1.0-sources.jar"), pattern);
	}

	@Test
	void fileNames() {

		assertTrue(Installer.isInstallableName("Foo_.jar"));
		assertTrue(!Installer.isInstallableName("../Foo_.jar"));
		assertTrue(!Installer.isInstallableName(".hidden.jar"));
		assertTrue(!Installer.isInstallableName("x.exe"));
		assertTrue(!Installer.isInstallableName(".jar"));
	}

	private static Release.Asset asset(String name) {

		return new Release.Asset(name, "https://example.org/" + name, null, -1);
	}
}
