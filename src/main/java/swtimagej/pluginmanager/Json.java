// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A small JSON reader and writer. The plugin carries its own instead of a library because all ImageJ
 * plugins share one class loader, where a bundled JSON library could clash with another plugin's copy.
 * Objects become {@link LinkedHashMap}s, arrays {@link ArrayList}s and numbers {@link Long}s or
 * {@link Double}s.
 */
final class Json {

	private Json() {
	}

	static Object parse(String text) throws IOException {

		Parser parser = new Parser(text);
		parser.skipWhitespace();
		Object value = parser.value(0);
		parser.skipWhitespace();
		if(parser.pos != text.length())
			throw parser.error("Unexpected text after the JSON value");
		return value;
	}

	@SuppressWarnings("unchecked")
	static Map<String, Object> asObject(Object value, String what) throws IOException {

		if(value instanceof Map)
			return (Map<String, Object>)value;
		throw new IOException("Expected a JSON object for " + what);
	}

	@SuppressWarnings("unchecked")
	static List<Object> asArray(Object value, String what) throws IOException {

		if(value instanceof List)
			return (List<Object>)value;
		throw new IOException("Expected a JSON array for " + what);
	}

	/** Returns the value as text (numbers and booleans converted), or null if missing or JSON null. */
	static String string(Map<String, Object> object, String key) {

		Object value = object.get(key);
		return value == null ? null : String.valueOf(value);
	}

	static long number(Map<String, Object> object, String key, long defaultValue) {

		return object.get(key) instanceof Number n ? n.longValue() : defaultValue;
	}

	static String write(Object value) {

		StringBuilder builder = new StringBuilder();
		write(builder, value, 0);
		builder.append('\n');
		return builder.toString();
	}

	private static void write(StringBuilder b, Object value, int indent) {

		if(value == null) {
			b.append("null");
		} else if(value instanceof String s) {
			quote(b, s);
		} else if(value instanceof Boolean || value instanceof Number) {
			b.append(value);
		} else if(value instanceof Map<?, ?> map) {
			if(map.isEmpty()) {
				b.append("{}");
				return;
			}
			b.append("{\n");
			Iterator<? extends Map.Entry<?, ?>> it = map.entrySet().iterator();
			while(it.hasNext()) {
				Map.Entry<?, ?> e = it.next();
				indent(b, indent + 1);
				quote(b, String.valueOf(e.getKey()));
				b.append(": ");
				write(b, e.getValue(), indent + 1);
				if(it.hasNext())
					b.append(',');
				b.append('\n');
			}
			indent(b, indent);
			b.append('}');
		} else if(value instanceof List<?> list) {
			if(list.isEmpty()) {
				b.append("[]");
				return;
			}
			b.append("[\n");
			for(int i = 0; i < list.size(); i++) {
				indent(b, indent + 1);
				write(b, list.get(i), indent + 1);
				if(i < list.size() - 1)
					b.append(',');
				b.append('\n');
			}
			indent(b, indent);
			b.append(']');
		} else {
			quote(b, value.toString());
		}
	}

	private static void indent(StringBuilder b, int indent) {

		for(int i = 0; i < indent; i++)
			b.append("  ");
	}

	private static void quote(StringBuilder b, String s) {

		b.append('"');
		for(int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			switch(c) {
				case '"' -> b.append("\\\"");
				case '\\' -> b.append("\\\\");
				case '\n' -> b.append("\\n");
				case '\r' -> b.append("\\r");
				case '\t' -> b.append("\\t");
				default -> {
					if(c < 0x20)
						b.append(String.format("\\u%04x", (int)c));
					else
						b.append(c);
				}
			}
		}
		b.append('"');
	}

	private static final class Parser {

		private static final int MAX_DEPTH = 200;
		private final String text;
		private int pos;

		Parser(String text) {
			this.text = text;
		}

		IOException error(String message) {

			return new IOException(message + " (JSON position " + pos + ")");
		}

		void skipWhitespace() {

			while(pos < text.length() && Character.isWhitespace(text.charAt(pos)))
				pos++;
		}

		Object value(int depth) throws IOException {

			if(depth > MAX_DEPTH)
				throw error("JSON nested too deeply");
			if(pos >= text.length())
				throw error("Unexpected end of JSON");
			char c = text.charAt(pos);
			return switch(c) {
				case '{' -> object(depth);
				case '[' -> array(depth);
				case '"' -> string();
				case 't' -> literal("true", Boolean.TRUE);
				case 'f' -> literal("false", Boolean.FALSE);
				case 'n' -> literal("null", null);
				default -> number();
			};
		}

		private Object literal(String word, Object value) throws IOException {

			if(!text.startsWith(word, pos))
				throw error("Unexpected character '" + text.charAt(pos) + "'");
			pos += word.length();
			return value;
		}

		private Map<String, Object> object(int depth) throws IOException {

			pos++; // {
			Map<String, Object> map = new LinkedHashMap<>();
			skipWhitespace();
			if(pos < text.length() && text.charAt(pos) == '}') {
				pos++;
				return map;
			}
			while(true) {
				skipWhitespace();
				if(pos >= text.length() || text.charAt(pos) != '"')
					throw error("Expected a quoted key");
				String key = string();
				skipWhitespace();
				expect(':');
				skipWhitespace();
				map.put(key, value(depth + 1));
				skipWhitespace();
				if(pos < text.length() && text.charAt(pos) == ',') {
					pos++;
					continue;
				}
				expect('}');
				return map;
			}
		}

		private List<Object> array(int depth) throws IOException {

			pos++; // [
			List<Object> list = new ArrayList<>();
			skipWhitespace();
			if(pos < text.length() && text.charAt(pos) == ']') {
				pos++;
				return list;
			}
			while(true) {
				skipWhitespace();
				list.add(value(depth + 1));
				skipWhitespace();
				if(pos < text.length() && text.charAt(pos) == ',') {
					pos++;
					continue;
				}
				expect(']');
				return list;
			}
		}

		private void expect(char c) throws IOException {

			if(pos >= text.length() || text.charAt(pos) != c)
				throw error("Expected '" + c + "'");
			pos++;
		}

		private String string() throws IOException {

			pos++; // opening quote
			StringBuilder b = new StringBuilder();
			while(true) {
				if(pos >= text.length())
					throw error("Unterminated string");
				char c = text.charAt(pos++);
				if(c == '"')
					return b.toString();
				if(c != '\\') {
					b.append(c);
					continue;
				}
				if(pos >= text.length())
					throw error("Unterminated escape");
				char e = text.charAt(pos++);
				switch(e) {
					case '"', '\\', '/' -> b.append(e);
					case 'b' -> b.append('\b');
					case 'f' -> b.append('\f');
					case 'n' -> b.append('\n');
					case 'r' -> b.append('\r');
					case 't' -> b.append('\t');
					case 'u' -> {
						if(pos + 4 > text.length())
							throw error("Incomplete \\u escape");
						try {
							b.append((char)Integer.parseInt(text.substring(pos, pos + 4), 16));
						} catch(NumberFormatException ex) {
							throw error("Invalid \\u escape");
						}
						pos += 4;
					}
					default -> throw error("Invalid escape \\" + e);
				}
			}
		}

		private Object number() throws IOException {

			int start = pos;
			while(pos < text.length() && "+-0123456789.eE".indexOf(text.charAt(pos)) >= 0)
				pos++;
			String n = text.substring(start, pos);
			if(n.isEmpty())
				throw error("Unexpected character '" + text.charAt(pos) + "'");
			try {
				if(n.indexOf('.') < 0 && n.indexOf('e') < 0 && n.indexOf('E') < 0) {
					try {
						return Long.parseLong(n);
					} catch(NumberFormatException tooLarge) {
						// fall through to double
					}
				}
				return Double.parseDouble(n);
			} catch(NumberFormatException ex) {
				pos = start;
				throw error("Invalid number '" + n + "'");
			}
		}
	}
}
