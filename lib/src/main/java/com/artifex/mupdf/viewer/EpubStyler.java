package com.artifex.mupdf.viewer;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

final class EpubStyler {
	private static final String FONT_ENTRY_PREFIX = ".clapdf/fonts/";

	private EpubStyler() {
	}

	static void rewrite(Context context, InputStream input, OutputStream output,
			ReaderAppearance appearance) throws IOException {
		try (ZipInputStream zip = new ZipInputStream(input);
			 ZipOutputStream epub = new ZipOutputStream(output)) {
			ZipEntry entry;
			boolean firstEntry = true;
			while ((entry = zip.getNextEntry()) != null) {
				String name = entry.getName();
				if (firstEntry) {
					if (!"mimetype".equals(name))
						throw new IOException("EPUB mimetype entry must be first");
					byte[] data = readEntry(zip);
					writeMimetype(epub, data);
					firstEntry = false;
				} else if (!name.startsWith(FONT_ENTRY_PREFIX)) {
					ZipEntry copy = new ZipEntry(name);
					if (entry.getTime() >= 0)
						copy.setTime(entry.getTime());
					epub.putNextEntry(copy);
					if (!entry.isDirectory()) {
						if (isMarkup(name)) {
							byte[] data = readEntry(zip);
							Charset charset = detectCharset(data);
							String html = new String(data, charset);
							html = injectCss(html, appearance.css(fontUrl(name, appearance)));
							epub.write(html.getBytes(charset));
						} else if (appearance.fontFile() != null && isPackageDocument(name)) {
							byte[] data = readEntry(zip);
							Charset charset = detectCharset(data);
							String packageDocument = injectFontManifest(
									new String(data, charset), name, appearance.fontFile());
							epub.write(packageDocument.getBytes(charset));
						} else {
							copyEntry(zip, epub);
						}
					}
					epub.closeEntry();
				} else {
					copyEntry(zip, null);
				}
				zip.closeEntry();
			}
			if (firstEntry)
				throw new IOException("EPUB archive is empty");

			String fontFile = appearance.fontFile();
			if (fontFile != null) {
				ZipEntry font = new ZipEntry(FONT_ENTRY_PREFIX + fontFile);
				epub.putNextEntry(font);
				try (InputStream fontInput = context.getAssets().open("fonts/" + fontFile)) {
					copyEntry(fontInput, epub);
				}
				epub.closeEntry();

				String licenseFile = fontFile.replace(".ttf", "-OFL.txt");
				ZipEntry license = new ZipEntry(FONT_ENTRY_PREFIX + licenseFile);
				epub.putNextEntry(license);
				try (InputStream licenseInput = context.getAssets().open(
						"fonts/licenses/" + licenseFile)) {
					copyEntry(licenseInput, epub);
				}
				epub.closeEntry();
			}
		}
	}

	private static boolean isMarkup(String entryName) {
		String name = entryName.toLowerCase(Locale.ROOT);
		return name.endsWith(".xhtml") || name.endsWith(".html") || name.endsWith(".htm");
	}

	private static boolean isPackageDocument(String entryName) {
		return entryName.toLowerCase(Locale.ROOT).endsWith(".opf");
	}

	private static String injectFontManifest(String packageDocument, String packagePath,
			String fontFile) throws IOException {
		String lower = packageDocument.toLowerCase(Locale.ROOT);
		int manifestEnd = lower.indexOf("</manifest>");
		if (manifestEnd < 0)
			throw new IOException("EPUB package document has no manifest");
		int slash = packagePath.lastIndexOf('/');
		String parent = slash < 0 ? "" : packagePath.substring(0, slash);
		int depth = parent.isEmpty() ? 0 : parent.split("/").length;
		StringBuilder href = new StringBuilder();
		for (int i = 0; i < depth; i++)
			href.append("../");
		href.append(FONT_ENTRY_PREFIX).append(fontFile);
		String item = "<item id=\"clapdf-generated-font\" href=\"" + href
				+ "\" media-type=\"font/ttf\"/>";
		return packageDocument.substring(0, manifestEnd) + item
				+ packageDocument.substring(manifestEnd);
	}

	private static String fontUrl(String entryName, ReaderAppearance appearance) {
		if (appearance.fontFile() == null)
			return "";
		int slash = entryName.lastIndexOf('/');
		String parent = slash < 0 ? "" : entryName.substring(0, slash);
		int depth = parent.isEmpty() ? 0 : parent.split("/").length;
		StringBuilder relative = new StringBuilder();
		for (int i = 0; i < depth; i++)
			relative.append("../");
		return relative.append(FONT_ENTRY_PREFIX).append(appearance.fontFile()).toString();
	}

	private static String injectCss(String document, String css) {
		if (css.isEmpty())
			return document;
		String lower = document.toLowerCase(Locale.ROOT);
		String style = "<style>" + css + "</style>";
		int headEnd = lower.indexOf("</head>");
		if (headEnd >= 0)
			return document.substring(0, headEnd) + style + document.substring(headEnd);
		int bodyStart = lower.indexOf("<body");
		if (bodyStart >= 0)
			return document.substring(0, bodyStart) + "<head>" + style + "</head>"
					+ document.substring(bodyStart);
		int htmlStart = lower.indexOf("<html");
		if (htmlStart >= 0) {
			int htmlTagEnd = lower.indexOf('>', htmlStart);
			if (htmlTagEnd >= 0)
				return document.substring(0, htmlTagEnd + 1) + "<head>" + style + "</head>"
						+ document.substring(htmlTagEnd + 1);
		}
		return style + document;
	}

	private static Charset detectCharset(byte[] data) throws IOException {
		if (data.length >= 2 && (data[0] & 0xff) == 0xff && (data[1] & 0xff) == 0xfe)
			return StandardCharsets.UTF_16LE;
		if (data.length >= 2 && (data[0] & 0xff) == 0xfe && (data[1] & 0xff) == 0xff)
			return StandardCharsets.UTF_16BE;
		if (data.length >= 3 && (data[0] & 0xff) == 0xef
				&& (data[1] & 0xff) == 0xbb && (data[2] & 0xff) == 0xbf)
			return StandardCharsets.UTF_8;

		String prefix = new String(data, 0, Math.min(data.length, 256), StandardCharsets.US_ASCII);
		int encoding = prefix.toLowerCase(Locale.ROOT).indexOf("encoding");
		if (encoding >= 0) {
			int equals = prefix.indexOf('=', encoding);
			if (equals >= 0) {
				int quote = equals + 1;
				while (quote < prefix.length() && Character.isWhitespace(prefix.charAt(quote)))
					quote++;
				if (quote < prefix.length()
						&& (prefix.charAt(quote) == '"' || prefix.charAt(quote) == '\'')) {
					char delimiter = prefix.charAt(quote++);
					int end = prefix.indexOf(delimiter, quote);
					if (end > quote) {
						try {
							return Charset.forName(prefix.substring(quote, end));
						} catch (IllegalArgumentException e) {
							throw new IOException("Unsupported EPUB XHTML encoding", e);
						}
					}
				}
			}
		}
		return StandardCharsets.UTF_8;
	}

	private static void writeMimetype(ZipOutputStream output, byte[] data) throws IOException {
		ZipEntry mimetype = new ZipEntry("mimetype");
		CRC32 crc = new CRC32();
		crc.update(data);
		mimetype.setMethod(ZipEntry.STORED);
		mimetype.setSize(data.length);
		mimetype.setCompressedSize(data.length);
		mimetype.setCrc(crc.getValue());
		output.putNextEntry(mimetype);
		output.write(data);
		output.closeEntry();
	}

	private static byte[] readEntry(InputStream input) throws IOException {
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		copyEntry(input, output);
		return output.toByteArray();
	}

	private static void copyEntry(InputStream input, OutputStream output) throws IOException {
		if (output == null) {
			byte[] discard = new byte[8192];
			while (input.read(discard) != -1) {
				// Skip a previously injected font entry.
			}
			return;
		}
		byte[] buffer = new byte[8192];
		int count;
		while ((count = input.read(buffer)) != -1)
			output.write(buffer, 0, count);
	}
}
