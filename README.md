# SWTImageJ Plugin Manager

[![Build](https://github.com/Bio7/swtimagej-plugin-manager/actions/workflows/build.yml/badge.svg)](https://github.com/Bio7/swtimagej-plugin-manager/actions/workflows/build.yml)
[![License: EPL-2.0](https://img.shields.io/badge/License-EPL--2.0-blue.svg)](LICENSE)

A plugin for [SWTImageJ](https://github.com/eclipse-swtimagej/SWTImageJ) that installs, updates and removes
other plugins straight from their GitHub, GitLab or Codeberg releases. It adds
**Plugins > Plugin Manager...**.

![The Plugin Manager: plugins grouped by catalog, with install, update, remove and details buttons](docs/images/plugin-manager.png)

## Overview

* **One click to install, update or remove** a plugin. New plugins appear in the menus right away,
  with no restart.
* **Releases as the source.** Plugin authors publish a release as usual; the manager finds the
  latest one and offers newer versions as updates. Pinned versions are possible
  (`/releases/tag/v1.0.0`).
* **GitHub, GitLab (also self-hosted), Gitea/Forgejo/Codeberg** or a direct https link.
* **Catalogs** list plugins with a name and description; the list groups the plugins by catalog.
* **Default sources for organizations.** A company, institute or course that ships SWTImageJ can
  offer its own catalogs and repositories in a [`plugin-manager.properties`](#default-sources-for-companies-and-institutes-that-ship-swtimagej)
  file.
* **Safe.** Every file is checked against its SHA-256 checksum where the server provides one. Only
  files the manager installed are removed. Shared libraries are tracked. Each install is confirmed
  first, showing where the files come from:

  ![Confirmation before an install](docs/images/confirm-install.png)
* **Works with Windows file locks.** A jar that is in use is replaced at the next start of
  SWTImageJ, never half-way.
* **Gentle on GitHub's request limit**: answers are cached, and a `GITHUB_TOKEN` can be used.
* **No extra libraries**: only the JDK, SWT and ImageJ, so it cannot clash with other plugins (see
  [How it works](#how-it-works)).
* **Sharp icons** at any screen scale (SVG).

Plugins are installed from the **releases** of their repositories:

* **GitHub** (`https://github.com/owner/repo`)
* **GitLab**, also self-hosted (`https://gitlab.com/group/project`)
* **Gitea / Forgejo**, e.g. Codeberg (`https://codeberg.org/owner/repo`)
* a direct **https link** to a plugin file (`.jar`, `.ijm`, `.py`, `.js`, `.bsh`) or a zip bundle

The list of plugins comes from [catalogs](#catalogs). The default catalog ([catalog.json](catalog.json))
offers:

| Plugin | Repository |
|---|---|
| Bio-Formats (SWT) | https://github.com/Bio7/swtimagej-bioformats |
| Zarr / Pyramid Reader | https://github.com/Bio7/swtimagej-zarr |
| GPU Plugins | https://github.com/Bio7/swtimagej-gpu |
| AI Models | https://github.com/Bio7/swtimagej-ai-models |
| FFmpeg Recorder | https://github.com/Bio7/swtimagej-ffmpeg |
| Thumbnail Viewer | https://github.com/Bio7/swtimagej-thumbnails |
| BoofCV (SWT) | https://github.com/Bio7/swtimagej-boofcv |
| LLM Assistant | https://github.com/Bio7/swtimagej-llm-assistant |
| Plugin Manager (this plugin) | https://github.com/Bio7/swtimagej-plugin-manager |

Any other repository can be added with **Add from URL...**.

## Installation

Download `Plugin_Manager.jar` from the [Releases](https://github.com/Bio7/swtimagej-plugin-manager/releases).
Then drag it onto the SWTImageJ window, or use *Plugins > Install...*, or copy it into the `plugins`
folder and restart SWTImageJ. After that the Plugin Manager also updates itself.

## Using it

* **Install / Update**: installs the selected plugins or their new versions. A dialog first shows
  where the files come from.
* **Remove**: deletes the files the manager installed for the selected plugins. Files it did not
  install are never deleted.
* **Update All**: installs every available update.
* **Add from URL...**: installs a plugin from a repository (or file link) that no catalog lists. The
  latest release is used. Add `/releases/tag/<tag>` to the URL to keep a fixed version. You can
  give file patterns such as `My_Plugin*.jar` if the release has other files too.
* **Sources...**: the sources offered by default, which you can turn off, and the catalogs and
  repositories you added.

New plugins appear in the menus right away (*Refresh Menus* is run for you).

### Updates and removal on Windows

Windows locks the jar files of plugins that are loaded. If a file cannot be replaced or deleted,
nothing is changed now. The whole change is written to `plugins.pending`, next to the plugins
folder, and SWTImageJ makes it at its next start. Until then the plugin shows *restart SWTImageJ to
finish*.

SWTImageJ versions that do not read `plugins.pending` yet are supported too. There, the Plugin
Manager applies the pending changes itself the next time it is opened.

## For plugin authors: publishing a plugin

1. Build the plugin as a jar with `_` in its name (ImageJ only puts jars with `_` in the
   menus) and a `plugins.config`.
2. Publish a release with the jar as a release file (asset). On GitHub, push a tag and create the
   release, e.g. with a workflow like [release.yml](.github/workflows/release.yml).
3. Use version tags like `v1.2.0`. The version is read from the tag, and newer tags are offered as
   updates.

Where the files go:

| File | Installed as |
|---|---|
| `My_Plugin.jar` (with `_`) | `plugins/My_Plugin.jar`, or `plugins/<folder>/` if the catalog names a folder |
| `library.jar` (no `_`) | `plugins/jars/library.jar` (a library: on the class path, not in the menus) |
| `my-plugin.jar` (no `_`, but contains `plugins.config`) | `plugins/my-plugin_.jar` (renamed, so ImageJ lists it) |
| `.ijm`, `.py`, `.js`, `.bsh`, `.class` | `plugins/` (or the folder) |

By default all `.jar`, `.ijm`, `.py`, `.js`, `.bsh` and `.class` files of a release are installed,
except `-sources.jar`, `-javadoc.jar` and `-tests.jar`, and the zip bundles (below). A file pattern
selects other files.

### Plugins with many libraries: a zip bundle

A plugin that needs libraries can be published as one zip that holds a `plugins` folder laid out
as in the SWTImageJ folder, at the top of the zip or inside one top folder:

```
my-plugin-1.0.zip
├─ my-plugin-1.0/README.md                  ignored
├─ my-plugin-1.0/LICENSE                    ignored
├─ my-plugin-1.0/plugins/My_Plugin.jar      → plugins/My_Plugin.jar
└─ my-plugin-1.0/plugins/jars/library.jar   → plugins/jars/library.jar
```

- Everything in the `plugins` folder is installed where it is in the zip, and every file is
  registered, so updates remove files that a newer bundle no longer has, and Remove deletes them all.
- Users can unpack the same zip into the SWTImageJ folder by hand.
- A zip without a `plugins` folder (examples, sources) is not installed. Zips named `-src`,
  `-sources`, `-javadoc` or `-docs` are not even downloaded.
- If the release also has the plugin jar as a separate file, the copy in the bundle is installed.
- Libraries shared with another installed plugin must be identical (same SHA-256). Otherwise the
  install stops and names the plugin to remove first.
- Unsafe names (`..`, absolute paths) stop the install; nothing is changed.

If two plugins ship the same library jar with the same content, it is installed once and only
removed with the last plugin that uses it.

## Catalogs

A catalog is a JSON file at an https URL (or a local `file:` URL), for example:

```json
{
  "name": "My lab's plugins",
  "plugins": [
    {
      "id": "my-plugin",
      "name": "My Plugin",
      "description": "What it does.",
      "homepage": "https://github.com/me/my-plugin",
      "source": { "type": "github", "repo": "me/my-plugin", "asset": "My_Plugin*.jar" }
    }
  ]
}
```

`source` fields:

| Field | Meaning |
|---|---|
| `type` | `github`, `gitlab`, `gitea` (also Forgejo/Codeberg) or `url` |
| `repo` | `owner/repo`; for GitLab also `group/subgroup/project` |
| `host` | the server, default `github.com`, `gitlab.com` or `codeberg.org` |
| `asset` | optional: comma separated file patterns (`*`, `?`) of the release files to install |
| `tag` | optional: a fixed release instead of the latest |
| `folder` | optional: a subfolder of `plugins` for the plugin files (gives a submenu) |
| `version`, `files` | `url` sources only: `"files": [{"url": "https://...", "sha256": "..."}]` |

Add catalogs in *Sources...*. The manager keeps its files in `<ImageJ>/plugin-manager/`:

* `catalogs.txt`: the catalog URLs you added
* `repositories.txt`: the repositories you added
* `disabled.txt`: the default sources you turned off
* `installed.json`: what is installed, with checksums

## Default sources: for companies and institutes that ship SWTImageJ

By default the manager offers the plugins of the SWTImageJ catalog. Anyone who ships SWTImageJ, such
as a company with its own plugins, an imaging facility or a course, can add their own catalogs and
repositories in a `plugin-manager.properties` file:

```properties
# Shown above the plugins of the repositories below
name = ACME Imaging
# Also offer the plugins of the SWTImageJ catalog (default: true)
swtimagej.catalog = true
# Catalogs (JSON files as above), numbered
catalog.1 = https://plugins.acme.example/swtimagej/catalog.json
catalog.2 = file:///S:/imaging/swtimagej/catalog.json
# Repositories, optionally followed by the files to install
repository.1 = https://github.com/acme/swtimagej-tools
repository.2 = https://gitlab.acme.example/imaging/analysis Acme_*.jar
```

The manager reads every one of these files that it finds:

1. at the path in the system property `swtimagej.pluginmanager.config`, e.g.
   `-Dswtimagej.pluginmanager.config=/opt/acme/plugin-manager.properties` in the launcher's `.ini`
   or `.cfg` file,
2. next to the `plugins` folder (in the ImageJ folder),
3. on the class path: in the root of a jar of the application.

Catalogs give their plugins a heading with the catalog's `name`. The plugins of the default
repositories appear under the `name` of the properties file. Users see the default sources in
*Sources...* and can turn them off there, but cannot remove them. A plugin listed in more than one
place is shown once: catalogs first, then default repositories, then the user's own.

Only `https:` and `file:` URLs are accepted, so a catalog can also sit on a network share. For
plugins that are not public, a catalog can use `url` sources with links to an internal server.

## Security

Plugins are programs. They run with the same rights as SWTImageJ and can read and change your
files, so install them only from sources you trust. The manager protects you as follows:

* It downloads over https only and never follows a redirect to http.
* It shows the source of every file and asks before installing.
* It checks the SHA-256 checksum when the source publishes one: GitHub does for all release files,
  and catalogs can list checksums for `url` sources. If a check fails, nothing is installed.
* It only writes inside the plugins folder, and it never overwrites files it did not install
  without asking first.
* It installs only the file types listed above, and never runs anything it downloaded.

Only public repositories are supported, and no login is needed.

### GitHub's request limit

Without a login GitHub answers 60 API requests per hour. The limit counts for the whole internet
connection, so in an office or institute all computers share it. To use few requests, the manager:

* keeps the answers in `plugin-manager/api-cache.json` and reuses those younger than 10 minutes
  without asking again (only the **Refresh** button always asks);
* sends older answers' ETags, and GitHub's "not modified" answers do not count against the limit;
* uses the last known answer when the limit is reached.

If the limit is still a problem, set the environment variable `GITHUB_TOKEN` to a GitHub token
(a fine-grained token with no permissions is enough). This allows 5000 requests per hour. The token
is only sent to `api.github.com`, never along a redirect.

## How it works

The Plugin Manager is an ordinary ImageJ plugin, loaded like every other plugin:

```
JDK (java.base, java.net.http, ...)
   ▲ parent
Application class loader: SWTImageJ (ij.*, SWT incl. SVG support, ...)
   ▲ parent              (parent first: the classes of the application always win)
ij.io.PluginClassLoader: ONE class loader shared by all plugins
   plugins/*.jar, plugins/<folder>/*.jar, plugins/jars/*.jar
   └─ Plugin_Manager.jar, GPU_Plugins.jar, Bio_Formats_SWT.jar, ...
```

* **It uses no other libraries.** It uses only the JDK (`java.net.http` for downloads, `MessageDigest`
  for checksums), SWT and the ImageJ API, plus a small JSON parser of its own. All plugins share
  one class loader, so a JSON or HTTP library in `plugins/jars` could clash with another plugin's
  version of it. The jar contains only the manager's own classes, icons and `plugins.config`.
* **It installs files where ImageJ expects them.** Plugin jars go to `plugins/`, libraries to
  `plugins/jars/`, scripts and macros to `plugins/` (see [the table above](#for-plugin-authors-publishing-a-plugin)).
* **It updates the menus.** After an install it calls *Refresh Menus*. SWTImageJ then creates a
  new plugin class loader that sees the new jars, so the plugin can be used at once.
* **It deals with locked jars.** The old class loader is never closed, and on Windows the jars it
  has loaded stay locked. The manager tries the whole change first and rolls it back if a file is
  in use. It then writes the change to `plugins.pending`, which SWTImageJ applies at its next start,
  before any jar is loaded. Older SWTImageJ versions that do not do this are covered too: the
  manager applies the file itself when it is next opened.

The manager's own state is kept in `<ImageJ>/plugin-manager/`, outside the plugins folder, because
ImageJ scans every subfolder of `plugins` for plugins and scripts.

### Why not PF4J?

[PF4J](https://github.com/pf4j/pf4j) is a well-known plugin framework for Java, so why is it not used?
It solves a different problem:

| | PF4J | ImageJ / SWTImageJ plugins (this manager) |
|---|---|---|
| Plugin format | its own descriptor (`plugin.properties` or manifest), `@Extension` classes and extension points | `plugins.config` or a `_` in the jar name, as in ImageJ for 25 years |
| Class loading | one class loader per plugin, with dependencies between plugins | one class loader shared by all plugins (`IJ.getClassLoader()`) |
| Lifecycle | start, stop and unload at runtime | loaded when first used |
| Download and update | not included (the separate `pf4j-update` uses its own repository format) | the main task: GitHub/GitLab/Gitea releases, checksums, Windows file locks |
| Existing ImageJ plugins, macros and scripts | would have to be rewritten as PF4J plugins | work as they are |

PF4J would add a second plugin system next to ImageJ's. Commands, macros, the script editor and
*Refresh Menus* all use ImageJ's class loader and would not see PF4J's plugins. It would also bring
libraries (PF4J, SLF4J) into the shared class loader. The manager therefore works with ImageJ's own
plugin mechanism and only adds what ImageJ lacks: finding, downloading, checking, updating and
removing plugins.

PF4J could become interesting if SWTImageJ ever wants isolated plugins, each with its own libraries
and with unloading at runtime. That would be a change to the core of SWTImageJ. The manager only
places files, so it could install such plugins too.

## Building

Requires Maven and JDK 25. SWTImageJ is needed for compiling only. By default the build uses the
`jar-with-dependencies` of a sibling SWTImageJ checkout (`../SWTImageJ/app/target/`). Build it there
with `mvn -f app/pom.xml package`, or point to another jar:

```
mvn verify -Dswtimagej.jar=/path/to/SWTImageJ-jar-with-dependencies.jar
```

The plugin is `target/Plugin_Manager.jar`.

In Eclipse: *File > Import... > Maven > Existing Maven Projects*. The tests are JUnit 5 (*Run As >
JUnit Test*). To try the manager, copy `target/Plugin_Manager.jar` into the `plugins` folder of
SWTImageJ and restart it.

The icons are SVG files in
[src/main/resources/swtimagej/pluginmanager/icons](src/main/resources/swtimagej/pluginmanager/icons)
(16 x 16 for buttons, 32 x 32 for the plugin rows). SWT renders them sharply at every screen scale; this
needs the `org.eclipse.swt.svg` fragment, which SWTImageJ includes. Without it the window shows text
instead of icons.

## License

[Eclipse Public License 2.0](LICENSE)
