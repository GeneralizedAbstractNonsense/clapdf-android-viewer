package com.artifex.mupdf.viewer;

import android.content.Context;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class SpreadsheetDocumentConverter {
	private static final int MAX_ENTRIES = 20000;
	private static final long MAX_XML_ENTRY_BYTES = 128L * 1024L * 1024L;
	private static final String RELATIONSHIP_NS =
			"http://schemas.openxmlformats.org/officeDocument/2006/relationships";

	private SpreadsheetDocumentConverter() {
	}

	static void convertXlsx(Context context, InputStream input, OutputStream output,
			String userCss) throws IOException {
		File staging = File.createTempFile("clapdf-xlsx-", "", context.getCacheDir());
		if (!staging.delete() || !staging.mkdir())
			throw new IOException("Unable to create spreadsheet staging directory");

		try {
			Map<String, File> entries = extractXmlEntries(input, staging);
			File workbook = entries.get("xl/workbook.xml");
			File relationships = entries.get("xl/_rels/workbook.xml.rels");
			if (workbook == null || relationships == null)
				throw new IOException("XLSX package is missing workbook metadata");

			Map<String, String> sheetTargets = parseRelationships(relationships);
			ArrayList<SheetInfo> sheets = parseWorkbook(workbook, sheetTargets);
			ArrayList<String> sharedStrings = parseSharedStrings(entries.get("xl/sharedStrings.xml"));

			BufferedWriter writer = new BufferedWriter(
					new OutputStreamWriter(output, StandardCharsets.UTF_8));
			writer.write("<!doctype html><html><head><meta charset=\"utf-8\"><style>"
					+ "body{font-family:sans-serif;margin:8px}"
					+ "table{border-collapse:collapse;width:max-content;font-size:13pt}"
					+ "td{border:1px solid #888;padding:8px 12px;white-space:nowrap;vertical-align:top}"
					+ "tr:nth-child(even){background-color:#fafafc}"
					+ "h2{font-size:1.2em;margin:1.2em 0 .4em}"
					+ userCss + "</style></head><body>");

			int convertedSheets = 0;
			for (SheetInfo sheet : sheets) {
				File source = entries.get(sheet.path);
				if (source == null)
					throw new IOException("XLSX worksheet is missing: " + sheet.name);
				writer.write("<h2>");
				writeEscaped(writer, sheet.name);
				writer.write("</h2><table>");
				parseWorksheet(source, sharedStrings, writer);
				writer.write("</table>");
				convertedSheets++;
			}
			if (convertedSheets == 0)
				throw new IOException("XLSX workbook contains no worksheets");
			writer.write("</body></html>");
			writer.flush();
		} finally {
			deleteStagingDirectory(staging);
		}
	}

	private static Map<String, File> extractXmlEntries(InputStream input, File staging)
			throws IOException {
		Map<String, File> entries = new HashMap<String, File>();
		int entryCount = 0;
		try (ZipInputStream zip = new ZipInputStream(input)) {
			ZipEntry entry;
			while ((entry = zip.getNextEntry()) != null) {
				if (++entryCount > MAX_ENTRIES)
					throw new IOException("XLSX package contains too many entries");
				String name = entry.getName();
				if (!isNeededXmlEntry(name) || entry.isDirectory()) {
					drain(zip);
				} else {
					if (entries.containsKey(name))
						throw new IOException("XLSX package contains duplicate entry " + name);
					File extracted = File.createTempFile("entry-", ".xml", staging);
					try (OutputStream output = new FileOutputStream(extracted)) {
						copyLimited(zip, output, MAX_XML_ENTRY_BYTES);
					}
					entries.put(name, extracted);
				}
				zip.closeEntry();
			}
		}
		return entries;
	}

	private static boolean isNeededXmlEntry(String name) {
		return "xl/workbook.xml".equals(name)
				|| "xl/_rels/workbook.xml.rels".equals(name)
				|| "xl/sharedStrings.xml".equals(name)
				|| (name.startsWith("xl/worksheets/") && name.endsWith(".xml"));
	}

	private static Map<String, String> parseRelationships(File file) throws IOException {
		Map<String, String> relationships = new HashMap<String, String>();
		try (ParserInput source = createParser(file)) {
			XmlPullParser parser = source.parser;
			for (int event = parser.getEventType(); event != XmlPullParser.END_DOCUMENT;
					event = parser.next()) {
				if (event != XmlPullParser.START_TAG || !"Relationship".equals(parser.getName()))
					continue;
				String id = parser.getAttributeValue(null, "Id");
				String target = parser.getAttributeValue(null, "Target");
				if (id != null && target != null)
					relationships.put(id, normalizeWorkbookTarget(target));
			}
		} catch (XmlPullParserException e) {
			throw new IOException("Unable to parse XLSX relationships", e);
		}
		return relationships;
	}

	private static ArrayList<SheetInfo> parseWorkbook(File file,
			Map<String, String> sheetTargets) throws IOException {
		ArrayList<SheetInfo> sheets = new ArrayList<SheetInfo>();
		try (ParserInput source = createParser(file)) {
			XmlPullParser parser = source.parser;
			for (int event = parser.getEventType(); event != XmlPullParser.END_DOCUMENT;
					event = parser.next()) {
				if (event != XmlPullParser.START_TAG || !"sheet".equals(parser.getName()))
					continue;
				String name = parser.getAttributeValue(null, "name");
				String id = parser.getAttributeValue(RELATIONSHIP_NS, "id");
				String path = sheetTargets.get(id);
				if (name != null && path != null)
					sheets.add(new SheetInfo(name, path));
			}
		} catch (XmlPullParserException e) {
			throw new IOException("Unable to parse XLSX workbook", e);
		}
		return sheets;
	}

	private static ArrayList<String> parseSharedStrings(File file) throws IOException {
		ArrayList<String> strings = new ArrayList<String>();
		if (file == null)
			return strings;
		try (ParserInput source = createParser(file)) {
		XmlPullParser parser = source.parser;
		StringBuilder current = null;
		boolean inPhoneticRun = false;
			for (int event = parser.getEventType(); event != XmlPullParser.END_DOCUMENT;
					event = parser.next()) {
				if (event == XmlPullParser.START_TAG) {
					if ("si".equals(parser.getName()))
						current = new StringBuilder();
					else if ("rPh".equals(parser.getName()))
						inPhoneticRun = true;
				} else if (event == XmlPullParser.TEXT && current != null && !inPhoneticRun) {
					current.append(parser.getText());
				} else if (event == XmlPullParser.END_TAG) {
					if ("rPh".equals(parser.getName()))
						inPhoneticRun = false;
					else if ("si".equals(parser.getName()) && current != null) {
						strings.add(current.toString());
						current = null;
					}
				}
			}
		} catch (XmlPullParserException e) {
			throw new IOException("Unable to parse XLSX shared strings", e);
		}
		return strings;
	}

	private static void parseWorksheet(File file, ArrayList<String> sharedStrings,
			BufferedWriter writer) throws IOException {
		try (ParserInput source = createParser(file)) {
			XmlPullParser parser = source.parser;
			TreeMap<Integer, String> cells = null;
			String cellType = null;
			StringBuilder cellValue = null;
			int cellColumn = -1;
			boolean captureValue = false;
			for (int event = parser.getEventType(); event != XmlPullParser.END_DOCUMENT;
					event = parser.next()) {
				if (event == XmlPullParser.START_TAG) {
					String name = parser.getName();
					if ("row".equals(name)) {
						cells = new TreeMap<Integer, String>();
					} else if ("c".equals(name) && cells != null) {
						cellColumn = columnIndex(parser.getAttributeValue(null, "r"));
						cellType = parser.getAttributeValue(null, "t");
						cellValue = new StringBuilder();
					} else if (cellValue != null
							&& ("v".equals(name) || "t".equals(name))) {
						captureValue = true;
					}
				} else if (event == XmlPullParser.TEXT && captureValue && cellValue != null) {
					cellValue.append(parser.getText());
				} else if (event == XmlPullParser.END_TAG) {
					String name = parser.getName();
					if ("v".equals(name) || "t".equals(name)) {
						captureValue = false;
					} else if ("c".equals(name) && cells != null && cellValue != null) {
						if (cellColumn >= 0)
							cells.put(cellColumn, resolveCellValue(cellValue.toString(),
									cellType, sharedStrings));
						cellValue = null;
						cellType = null;
						cellColumn = -1;
					} else if ("row".equals(name) && cells != null) {
						writeRow(writer, cells);
						cells = null;
					}
				}
			}
		} catch (XmlPullParserException e) {
			throw new IOException("Unable to parse XLSX worksheet", e);
		}
	}

	private static String resolveCellValue(String value, String type,
			ArrayList<String> sharedStrings) {
		if ("s".equals(type)) {
			try {
				int index = Integer.parseInt(value);
				return index >= 0 && index < sharedStrings.size()
						? sharedStrings.get(index) : value;
			} catch (NumberFormatException ignored) {
				return value;
			}
		}
		if ("b".equals(type))
			return "1".equals(value) ? "TRUE" : "FALSE";
		return value;
	}

	private static void writeRow(BufferedWriter writer, TreeMap<Integer, String> cells)
			throws IOException {
		writer.write("<tr>");
		int nextColumn = 0;
		for (Map.Entry<Integer, String> cell : cells.entrySet()) {
			int gap = cell.getKey() - nextColumn;
			if (gap > 0) {
				writer.write("<td");
				if (gap > 1)
					writer.write(" colspan=\"" + gap + "\"");
				writer.write("></td>");
			}
			writer.write("<td>");
			writeEscaped(writer, cell.getValue());
			writer.write("</td>");
			nextColumn = cell.getKey() + 1;
		}
		writer.write("</tr>");
	}

	private static int columnIndex(String cellReference) {
		if (cellReference == null)
			return -1;
		int column = 0;
		int index = 0;
		while (index < cellReference.length()
				&& Character.isLetter(cellReference.charAt(index))) {
			column = column * 26 + Character.toUpperCase(cellReference.charAt(index)) - 'A' + 1;
			index++;
		}
		return column > 0 ? column - 1 : -1;
	}

	private static String normalizeWorkbookTarget(String target) {
		ArrayList<String> components = new ArrayList<String>();
		String path = target.startsWith("/") ? target.substring(1) : "xl/" + target;
		for (String component : path.split("/")) {
			if (component.isEmpty() || ".".equals(component))
				continue;
			if ("..".equals(component)) {
				if (!components.isEmpty())
					components.remove(components.size() - 1);
			} else {
				components.add(component);
			}
		}
		StringBuilder normalized = new StringBuilder();
		for (String component : components) {
			if (normalized.length() > 0)
				normalized.append('/');
			normalized.append(component);
		}
		return normalized.toString();
	}

	private static ParserInput createParser(File file) throws IOException {
		XmlPullParser parser = Xml.newPullParser();
		FileInputStream input = new FileInputStream(file);
		try {
			parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
			parser.setInput(input, null);
		} catch (XmlPullParserException e) {
			try {
				input.close();
			} catch (IOException closeError) {
				e.addSuppressed(closeError);
			}
			throw new IOException("Unable to initialize XLSX XML parser", e);
		}
		return new ParserInput(parser, input);
	}

	private static void copyLimited(InputStream input, OutputStream output, long limit)
			throws IOException {
		byte[] buffer = new byte[8192];
		int count;
		long total = 0;
		while ((count = input.read(buffer)) != -1) {
			total += count;
			if (total > limit)
				throw new IOException("XLSX XML entry exceeds the supported size");
			output.write(buffer, 0, count);
		}
	}

	private static void drain(InputStream input) throws IOException {
		byte[] buffer = new byte[8192];
		while (input.read(buffer) != -1) {
			// Unneeded ZIP entries are streamed past without extraction.
		}
	}

	private static void writeEscaped(BufferedWriter writer, String value) throws IOException {
		for (int i = 0; i < value.length(); i++) {
			switch (value.charAt(i)) {
			case '&':
				writer.write("&amp;");
				break;
			case '<':
				writer.write("&lt;");
				break;
			case '>':
				writer.write("&gt;");
				break;
			case '"':
				writer.write("&quot;");
				break;
			default:
				writer.write(value.charAt(i));
			}
		}
	}

	private static void deleteStagingDirectory(File staging) {
		File[] entries = staging.listFiles();
		if (entries != null) {
			for (File entry : entries)
				if (!entry.delete())
					android.util.Log.w("MuPDF", "Unable to delete spreadsheet cache file " + entry);
		}
		if (!staging.delete())
			android.util.Log.w("MuPDF", "Unable to delete spreadsheet staging directory " + staging);
	}

	private static final class SheetInfo {
		final String name;
		final String path;

		SheetInfo(String name, String path) {
			this.name = name;
			this.path = path;
		}
	}

	private static final class ParserInput implements AutoCloseable {
		final XmlPullParser parser;
		private final InputStream input;

		ParserInput(XmlPullParser parser, InputStream input) {
			this.parser = parser;
			this.input = input;
		}

		@Override
		public void close() throws IOException {
			input.close();
		}
	}
}
