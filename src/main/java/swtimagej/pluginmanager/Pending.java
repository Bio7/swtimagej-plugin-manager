// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * File operations that could not be done while SWTImageJ runs, because Windows locks the jar files of loaded
 * plugins. They are written to {@code <ImageJ>/plugins.pending} and applied by SWTImageJ at its next start,
 * before it scans the plugins folder ({@code ij.plugin.PendingPluginOperations}). The manager also applies
 * what it can when it opens, for SWTImageJ versions without that support.
 * <p>
 * Format, one operation per line, absolute paths separated by a tab; lines starting with # are comments:
 *
 * <pre>
 * delete	&lt;file in the plugins folder&gt;
 * move	&lt;file in the ImageJ folder&gt;	&lt;file in the plugins folder&gt;
 * </pre>
 */
final class Pending {

	record Op(String kind, File source, File target) {
	}

	private final Home home;
	private final List<Op> ops = new ArrayList<>();

	private Pending(Home home) {
		this.home = home;
	}

	static Pending load(Home home) throws IOException {

		Pending pending = new Pending(home);
		File file = home.pendingFile();
		if(!file.isFile())
			return pending;
		for(String line : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
			if(line.isBlank() || line.startsWith("#"))
				continue;
			String[] parts = line.split("\t");
			if(parts.length == 2 && parts[0].equals("delete"))
				pending.ops.add(new Op("delete", null, new File(parts[1])));
			else if(parts.length == 3 && parts[0].equals("move"))
				pending.ops.add(new Op("move", new File(parts[1]), new File(parts[2])));
		}
		return pending;
	}

	boolean isEmpty() {

		return ops.isEmpty();
	}

	void delete(File target) {

		ops.add(new Op("delete", null, target.getAbsoluteFile()));
	}

	void move(File source, File target) {

		ops.add(new Op("move", source.getAbsoluteFile(), target.getAbsoluteFile()));
	}

	/** True if an operation will still change this file. */
	boolean touches(File f) {

		File a = f.getAbsoluteFile();
		for(Op op : ops) {
			if(op.target().getAbsoluteFile().equals(a))
				return true;
		}
		return false;
	}

	void save() throws IOException {

		File file = home.pendingFile();
		if(ops.isEmpty()) {
			Files.deleteIfExists(file.toPath());
			return;
		}
		StringBuilder b = new StringBuilder();
		b.append("# SWTImageJ: changes to the plugins folder that are made at the next start (written by the Plugin Manager)\n");
		for(Op op : ops) {
			b.append(op.kind());
			if(op.source() != null)
				b.append('\t').append(op.source().getPath());
			b.append('\t').append(op.target().getPath()).append('\n');
		}
		File tmp = new File(file.getPath() + ".tmp");
		Files.writeString(tmp.toPath(), b, StandardCharsets.UTF_8);
		Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
	}

	/** Does what is possible now and keeps the rest. Returns the number of operations done. */
	int apply() throws IOException {

		int done = 0;
		List<Op> remaining = new ArrayList<>();
		for(Op op : ops) {
			if(applyOne(op))
				done++;
			else
				remaining.add(op);
		}
		ops.clear();
		ops.addAll(remaining);
		save();
		return done;
	}

	private boolean applyOne(Op op) {

		try {
			if(!Home.isInside(home.plugins, op.target()))
				return true; // never touch anything outside the plugins folder: drop the operation
			if(op.kind().equals("delete")) {
				Files.deleteIfExists(op.target().toPath());
				return true;
			}
			if(!Home.isInside(home.root, op.source()) || !op.source().isFile())
				return true; // invalid or already moved: drop
			File parent = op.target().getParentFile();
			if(parent != null && !parent.isDirectory() && !parent.mkdirs())
				return false;
			Files.move(op.source().toPath(), op.target().toPath(), StandardCopyOption.REPLACE_EXISTING);
			return true;
		} catch(IOException locked) {
			return false;
		}
	}
}
