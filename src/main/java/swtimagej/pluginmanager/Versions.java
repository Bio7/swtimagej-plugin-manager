// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import java.math.BigInteger;

/**
 * Compares release versions such as {@code 1.2.0}, {@code v1.10} or {@code 2.0.0-beta.1}. Numeric parts are
 * compared as numbers, a version with a qualifier ({@code -beta}, {@code -SNAPSHOT}) is older than the same
 * version without one, and build metadata after {@code +} is ignored.
 */
final class Versions {

	private Versions() {
	}

	/** Strips a leading "v" from tags like "v1.2.0". */
	static String normalize(String version) {

		if(version == null)
			return null;
		String v = version.trim();
		if(v.length() > 1 && (v.charAt(0) == 'v' || v.charAt(0) == 'V')) {
			if(Character.isDigit(v.charAt(1)))
				v = v.substring(1); // v1.2
			else if(v.length() > 2 && (v.charAt(1) == '.' || v.charAt(1) == '-') && Character.isDigit(v.charAt(2)))
				v = v.substring(2); // v.1.2, v-1.2
		}
		return v.isEmpty() ? null : v;
	}

	/** Returns a negative number if a is older than b, 0 if they are equal, positive if a is newer. Unknown (null) versions are oldest. */
	static int compare(String a, String b) {

		a = stripBuild(normalize(a));
		b = stripBuild(normalize(b));
		if(a == null || b == null)
			return a == null ? (b == null ? 0 : -1) : 1;
		String[] pa = a.split("-", 2);
		String[] pb = b.split("-", 2);
		int c = compareDotted(pa[0], pb[0]);
		if(c != 0)
			return c;
		boolean qa = pa.length > 1, qb = pb.length > 1;
		if(!qa && !qb)
			return 0;
		if(!qa)
			return 1;
		if(!qb)
			return -1;
		return compareDotted(pa[1], pb[1]);
	}

	static boolean isNewer(String candidate, String installed) {

		return candidate != null && compare(candidate, installed) > 0;
	}

	private static String stripBuild(String v) {

		if(v == null)
			return null;
		int plus = v.indexOf('+');
		return plus < 0 ? v : v.substring(0, plus);
	}

	private static int compareDotted(String a, String b) {

		String[] xa = a.split("[.]");
		String[] xb = b.split("[.]");
		int n = Math.max(xa.length, xb.length);
		for(int i = 0; i < n; i++) {
			String sa = i < xa.length ? xa[i] : "0";
			String sb = i < xb.length ? xb[i] : "0";
			boolean na = isNumber(sa), nb = isNumber(sb);
			int c;
			if(na && nb)
				c = new BigInteger(sa).compareTo(new BigInteger(sb));
			else if(na)
				c = -1; // numeric identifiers sort before alphanumeric ones
			else if(nb)
				c = 1;
			else
				c = sa.compareToIgnoreCase(sb);
			if(c != 0)
				return c;
		}
		return 0;
	}

	private static boolean isNumber(String s) {

		if(s.isEmpty())
			return false;
		for(int i = 0; i < s.length(); i++) {
			if(!Character.isDigit(s.charAt(i)))
				return false;
		}
		return true;
	}
}
