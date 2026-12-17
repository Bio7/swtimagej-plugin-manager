// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

/** One plugin in the list: offered by a catalog or repository, installed or not. */
final class PluginRow {

	final Catalog.Entry entry;
	final Registry.Installed installed;
	/** The heading the plugin is listed under (catalog name, "Added by you", ...). */
	final String group;
	Release release;
	String error;

	PluginRow(Catalog.Entry entry, Registry.Installed installed, String group) {
		this.entry = entry;
		this.installed = installed;
		this.group = group;
	}

	String name() {

		return entry.name();
	}

	boolean canInstall() {

		return installed == null && entry.source() != null;
	}

	boolean canUpdate() {

		return installed != null && installed.state == Registry.State.INSTALLED && release != null && Versions.isNewer(release.version(), installed.version);
	}

	boolean canRemove() {

		return installed != null && installed.state == Registry.State.INSTALLED;
	}

	boolean isPending() {

		return installed != null && installed.state != Registry.State.INSTALLED;
	}

	String status() {

		if(installed != null) {
			if(installed.state == Registry.State.PENDING_INSTALL)
				return "Restart to finish";
			if(installed.state == Registry.State.PENDING_REMOVAL)
				return "Removed at restart";
			if(canUpdate())
				return "Update available";
			return error != null ? "Installed (no update check)" : "Installed";
		}
		return error != null ? "Not available" : "Not installed";
	}

	String installedVersion() {

		return installed == null ? "" : installed.version != null ? installed.version : "?";
	}

	String availableVersion() {

		return release != null && release.version() != null ? release.version() : "";
	}

	/** The icon of the row (see Icons). */
	String iconName() {

		if(isPending())
			return "plugin-pending";
		if(canUpdate())
			return "plugin-update";
		if(installed != null)
			return "plugin-installed";
		return error != null ? "plugin-unavailable" : "plugin";
	}

	/** One line, for tests and accessibility: name | installed | available | status | source. */
	String summary() {

		return name() + " | " + installedVersion() + " | " + availableVersion() + " | " + status() + " | " + (entry.source() != null ? entry.source().describe() : "");
	}

	boolean matches(String query) {

		if(query.isEmpty())
			return true;
		String text = (name() + " " + entry.id() + " " + (entry.description() == null ? "" : entry.description())).toLowerCase(java.util.Locale.ROOT);
		return text.contains(query);
	}
}
