// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * A release zip that holds a {@code plugins} folder, laid out as in the SWTImageJ folder, for example
 *
 * <pre>
 * my-plugin-1.0.zip
 *   my-plugin-1.0/README.md                 (ignored)
 *   my-plugin-1.0/plugins/My_Plugin.jar     -> plugins/My_Plugin.jar
 *   my-plugin-1.0/plugins/jars/library.jar  -> plugins/jars/library.jar
 * </pre>
 *
 * The {@code plugins} folder may be at the top of the zip or inside one top folder. Everything in it is
 * installed where the author put it; everything else (README, LICENSE, ...) is ignored.
 */
final class Bundle {

	/** Limits against damaged or malicious zips. */
	static final long MAX_BYTES = 8L << 30;
	static final int MAX_FILES = 20000;

	/** A file of the bundle: its path below {@code plugins/} and the extracted copy. */
	record File(String target, Path extracted) {
	}

	private Bundle() {
	}

	/**
	 * The folder in the zip that holds {@code plugins/}: "" (top) or "name/", or null if the zip is no bundle
	 * (or no zip at all).
	 */
	static String root(Path zip) {

		try (ZipFile z = new ZipFile(zip.toFile())) {
			String best = null;
			Enumeration<? extends ZipEntry> entries = z.entries();
			while(entries.hasMoreElements()) {
				String name = entries.nextElement().getName().replace('\\', '/');
				int i = name.indexOf("plugins/");
				if(i < 0)
					continue;
				String prefix = name.substring(0, i);
				if(prefix.isEmpty() || (prefix.indexOf('/') == prefix.length() - 1 && !ignored(prefix))) {
					if(best == null || prefix.length() < best.length())
						best = prefix;
				}
			}
			return best;
		} catch(IOException notAZip) {
			return null;
		}
	}

	/** Extracts the files below {@code root + "plugins/"} into dir. */
	static List<File> extract(Path zip, String root, Path dir) throws IOException {

		String base = root + "plugins/";
		List<File> files = new ArrayList<>();
		long total = 0;
		try (ZipFile z = new ZipFile(zip.toFile())) {
			Enumeration<? extends ZipEntry> entries = z.entries();
			while(entries.hasMoreElements()) {
				ZipEntry e = entries.nextElement();
				String name = e.getName().replace('\\', '/');
				if(e.isDirectory() || !name.startsWith(base))
					continue;
				String target = name.substring(base.length());
				if(target.isEmpty())
					continue;
				if(!safe(target)) // before ignored(): ".." also starts with "."
					throw new IOException(zip.getFileName() + " contains a file with an unsafe name: " + name);
				if(ignored(target))
					continue;
				if(files.size() >= MAX_FILES)
					throw new IOException(zip.getFileName() + " has more than " + MAX_FILES + " files.");
				Path out = dir.resolve(String.valueOf(files.size())).resolve(target.substring(target.lastIndexOf('/') + 1));
				Files.createDirectories(out.getParent());
				try (InputStream in = z.getInputStream(e); OutputStream os = Files.newOutputStream(out)) {
					byte[] buffer = new byte[1 << 16];
					int n;
					while((n = in.read(buffer)) > 0) {
						total += n;
						if(total > MAX_BYTES)
							throw new IOException(zip.getFileName() + " unpacks to more than " + (MAX_BYTES >> 30) + " GB.");
						os.write(buffer, 0, n);
					}
				}
				files.add(new File(target, out));
			}
		}
		if(files.isEmpty())
			throw new IOException("The plugins folder of " + zip.getFileName() + " is empty.");
		return files;
	}

	/** Operating system clutter, not part of the plugin. */
	private static boolean ignored(String path) {

		for(String segment : path.split("/")) {
			String s = segment.toLowerCase(Locale.ROOT);
			if(s.startsWith(".") || s.equals("__macosx") || s.equals("thumbs.db") || s.equals("desktop.ini"))
				return true;
		}
		return false;
	}

	/** A relative path without "..", drive letters or empty segments. */
	static boolean safe(String path) {

		if(path.startsWith("/") || path.contains(":") || path.contains("//"))
			return false;
		for(String segment : path.split("/")) {
			if(segment.isEmpty() || segment.equals("..") || segment.equals("."))
				return false;
		}
		return true;
	}
}
