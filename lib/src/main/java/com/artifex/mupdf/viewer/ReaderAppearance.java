package com.artifex.mupdf.viewer;

import android.content.SharedPreferences;

final class ReaderAppearance {
	static final int FONT_ORIGINAL = 0;
	static final int FONT_SANS = 1;
	static final int FONT_LITERATA = 2;
	static final int FONT_MERRIWEATHER = 3;
	static final int FONT_GOUDY = 4;
	static final int FONT_VOLLKORN = 5;

	static final int THEME_DAY = 0;
	static final int THEME_SEPIA = 1;
	static final int THEME_NIGHT = 2;

	static final int ALIGN_ORIGINAL = 0;
	static final int ALIGN_JUSTIFIED = 1;
	static final int ALIGN_LEFT = 2;

	private static final String[] FONT_NAMES = {
			"Original", "Sans Serif", "Literata", "Merriweather",
			"Goudy", "Vollkorn"
	};
	private static final String[] FONT_FAMILIES = {
			null, "sans-serif", "ReaderLiterata", "ReaderMerriweather",
			"ReaderGoudy", "ReaderVollkorn"
	};
	private static final String[] FONT_FILES = {
			null, null, "Literata.ttf", "Merriweather.ttf",
			"GoudyBookletter1911.ttf", "Vollkorn.ttf"
	};
	private static final float[] LINE_HEIGHTS = {1.2f, 1.5f, 1.8f, 2.0f};
	private static final int[] MARGINS = {4, 20, 40};

	int font = FONT_ORIGINAL;
	int textSize = 10;
	int lineSpacing = 1;
	int margin = 1;
	int alignment = ALIGN_ORIGINAL;
	int pageTheme = THEME_DAY;
	int brightness = -1;
	boolean nightLight;

	static ReaderAppearance fromPreferences(SharedPreferences preferences, String key) {
		ReaderAppearance appearance = new ReaderAppearance();
		appearance.font = preferences.getInt("readerFont" + key, FONT_ORIGINAL);
		appearance.textSize = preferences.getInt("readerTextSize" + key, 10);
		appearance.lineSpacing = preferences.getInt("readerLineSpacing" + key, 1);
		appearance.margin = preferences.getInt("readerMargin" + key, 1);
		appearance.alignment = preferences.getInt("readerAlignment" + key, ALIGN_ORIGINAL);
		appearance.pageTheme = preferences.getInt("readerTheme" + key,
				preferences.getBoolean("darkMode" + key, false) ? THEME_NIGHT : THEME_DAY);
		appearance.brightness = preferences.getInt("readerBrightness" + key, -1);
		appearance.nightLight = preferences.getBoolean("readerNightLight" + key, false);
		appearance.sanitize();
		return appearance;
	}

	void save(SharedPreferences preferences, String key) {
		preferences.edit()
				.putInt("readerFont" + key, font)
				.putInt("readerTextSize" + key, textSize)
				.putInt("readerLineSpacing" + key, lineSpacing)
				.putInt("readerMargin" + key, margin)
				.putInt("readerAlignment" + key, alignment)
				.putInt("readerTheme" + key, pageTheme)
				.putBoolean("darkMode" + key, pageTheme == THEME_NIGHT)
				.putInt("readerBrightness" + key, brightness)
				.putBoolean("readerNightLight" + key, nightLight)
				.apply();
	}

	String fontName() {
		return FONT_NAMES[font];
	}

	String css(String fontUrl) {
		StringBuilder css = new StringBuilder();
		if (font >= FONT_LITERATA && font < FONT_FILES.length) {
			css.append("@font-face{font-family:")
					.append(FONT_FAMILIES[font])
					.append(";src:url('")
					.append(fontUrl)
					.append("');}");
		}

		if (font != FONT_ORIGINAL) {
			css.append("body,p,div,span,li,pre,td,th{font-family:")
					.append(FONT_FAMILIES[font])
					.append(" !important;}");
		}

		css.append("body,p,div,span,li,pre,td,th{line-height:")
				.append(LINE_HEIGHTS[lineSpacing])
				.append(" !important;}");
		css.append("body{padding-left:")
				.append(MARGINS[margin])
				.append("px !important;padding-right:")
				.append(MARGINS[margin])
				.append("px !important;}");
		if (alignment != ALIGN_ORIGINAL)
			css.append("body,p,div,span,li,pre,td,th{text-align:")
					.append(alignment == ALIGN_JUSTIFIED ? "justify" : "left")
					.append(" !important;}");
		css.append("img,svg{max-width:100% !important;height:auto !important;}");
		return css.toString();
	}

	String fontFile() {
		return FONT_FILES[font];
	}

	private void sanitize() {
		font = clamp(font, FONT_ORIGINAL, FONT_VOLLKORN);
		textSize = clamp(textSize, 8, 24);
		lineSpacing = clamp(lineSpacing, 0, LINE_HEIGHTS.length - 1);
		margin = clamp(margin, 0, MARGINS.length - 1);
		alignment = clamp(alignment, ALIGN_ORIGINAL, ALIGN_LEFT);
		pageTheme = clamp(pageTheme, THEME_DAY, THEME_NIGHT);
		brightness = brightness < 0 ? -1 : clamp(brightness, 0, 100);
	}

	private static int clamp(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}
}
