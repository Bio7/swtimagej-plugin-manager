// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import java.util.List;

/**
 * A published version of a plugin and the files to download for it.
 *
 * @param version
 *            the version, e.g. "1.2.0", or null if unknown (a plain file link)
 * @param tag
 *            the release tag, e.g. "v1.2.0", or null
 * @param assets
 *            the installable files of the release
 * @param page
 *            the web page of the release, or null
 */
record Release(String version, String tag, List<Release.Asset> assets, String page) {

	/**
	 * One downloadable file.
	 *
	 * @param sha256
	 *            the expected SHA-256 checksum (hex), or null if the source publishes none
	 * @param size
	 *            the size in bytes, or -1 if unknown
	 */
	record Asset(String name, String url, String sha256, long size) {
	}
}
