// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import java.io.File;
import java.io.IOException;
import java.util.regex.Pattern;

/**
 * The folders the manager works in. Its own files (registry, downloads in progress) are kept in
 * {@code <ImageJ>/plugin-manager}, next to the plugins folder and not in it: ImageJ scans every subfolder of
 * the plugins folder for plugins, macros and scripts.
 */
final class Home {

	/** Name of the file with file operations that are applied at the next start of SWTImageJ. */
	static final String PENDING_FILE = "plugins.pending";
	private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9_+()\\[\\] -][A-Za-z0-9_.+()\\[\\] -]*");
	final File plugins;
	final File root;

	Home(File pluginsDir) {
		this.plugins = pluginsDir.getAbsoluteFile();
		File parent = plugins.getParentFile();
		this.root = parent != null ? parent : plugins;
	}

	/** The plugins folder of the running SWTImageJ. */
	static Home ofImageJ() {

		String path = ij.Menus.getPlugInsPath();
		if(path == null)
			throw new IllegalStateException("SWTImageJ has no plugins folder.");
		return new Home(new File(path));
	}

	File stateDir() throws IOException {

		File dir = new File(root, "plugin-manager");
		if(!dir.isDirectory() && !dir.mkdirs())
			throw new IOException("Cannot create " + dir);
		return dir;
	}

	File pendingFile() {

		return new File(root, PENDING_FILE);
	}

	/**
	 * Returns the file for a path relative to the plugins folder, such as "Foo_.jar", "jars/lib.jar" or
	 * "Sub/Foo_.jar". Rejects absolute paths, ".." and hidden names.
	 */
	File pluginFile(String relativePath) throws IOException {

		if(relativePath == null || relativePath.isEmpty())
			throw new IOException("Empty path");
		String[] segments = relativePath.split("/");
		if(segments.length > 3)
			throw new IOException("Path too deep: " + relativePath);
		File f = plugins;
		for(String segment : segments) {
			if(!SEGMENT.matcher(segment).matches())
				throw new IOException("Not allowed as a file name in the plugins folder: " + relativePath);
			f = new File(f, segment);
		}
		if(!isInside(plugins, f))
			throw new IOException("Outside the plugins folder: " + relativePath);
		return f;
	}

	static boolean isInside(File dir, File f) throws IOException {

		String d = dir.getCanonicalPath();
		String p = f.getCanonicalPath();
		return p.startsWith(d.endsWith(File.separator) ? d : d + File.separator);
	}

	/** The path of f relative to the plugins folder, with "/" separators, or null if it is outside. */
	String relative(File f) throws IOException {

		if(!isInside(plugins, f))
			return null;
		String d = plugins.getCanonicalPath();
		String rel = f.getCanonicalPath().substring(d.length());
		while(rel.startsWith(File.separator))
			rel = rel.substring(1);
		return rel.replace(File.separatorChar, '/');
	}
}
