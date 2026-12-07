package net.talaatharb.healthcatalog.service.protocol;

import java.awt.geom.Point2D;
import java.io.IOException;
import java.io.Writer;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

final class ProtocolPdfReader {
	private ProtocolPdfReader() { }

	record Glyph(float x, float y, float width, float height, String text) { }
	record Line(float y, String text) { }
	record Table(List<Float> xs, List<Float> ys, List<List<String>> rows) {
		float top() { return ys.getFirst(); }
		float bottom() { return ys.getLast(); }
	}
	record Page(int number, List<Line> lines, List<Table> tables) {
		String text() { return String.join("\n", lines.stream().map(Line::text).toList()); }
	}

	static void read(ProtocolExtractionRequest.Pdf source, Consumer<Page> consumer) throws IOException {
		if (Files.size(source.file()) > 100L * 1024 * 1024) {
			throw new IllegalArgumentException("Protocol PDF exceeds 100 MiB: " + source.file());
		}
		try (PDDocument doc = Loader.loadPDF(source.file().toFile(), IOUtils.createTempFileOnlyStreamCache())) {
			if (doc.getNumberOfPages() == 0 || doc.getNumberOfPages() > 10_000) {
				throw new IllegalArgumentException("Protocol PDF must contain 1 to 10000 pages");
			}
			var stripper = new LayoutStripper(consumer);
			stripper.setSortByPosition(true);
			stripper.writeText(doc, Writer.nullWriter());
		}
	}

	private static List<Line> lines(List<Glyph> glyphs) {
		var ordered = glyphs.stream().sorted(Comparator.comparingDouble(Glyph::y)
				.thenComparingDouble(Glyph::x)).toList();
		var bands = new ArrayList<List<Glyph>>();
		for (var glyph : ordered) {
			if (bands.isEmpty() || Math.abs(bands.getLast().getFirst().y() - glyph.y()) > 2) {
				bands.add(new ArrayList<>());
			}
			bands.getLast().add(glyph);
		}
		var result = new ArrayList<Line>();
		for (var band : bands) {
			band.sort(Comparator.comparingDouble(Glyph::x));
			var text = new StringBuilder();
			Glyph previous = null;
			for (var glyph : band) {
				if (previous != null && glyph.x() - previous.x() - previous.width()
						> Math.max(1, glyph.height() * .15)
						&& !text.isEmpty() && text.charAt(text.length() - 1) != ' ') {
					text.append(' ');
				}
				text.append(glyph.text());
				previous = glyph;
			}
			String value = text.toString().trim();
			if (!value.isEmpty()) result.add(new Line(band.getFirst().y(), value));
		}
		return result;
	}

	private static final class LayoutStripper extends PDFTextStripper {
		private final Consumer<Page> consumer;
		private final List<Glyph> glyphs = new ArrayList<>();
		private int pageNumber;

		LayoutStripper(Consumer<Page> consumer) throws IOException { this.consumer = consumer; }

		@Override protected void startPage(PDPage page) throws IOException {
			if (page.getRotation() != 0) {
				throw new IllegalArgumentException("Rotated protocol pages need normalization before extraction");
			}
			glyphs.clear();
			pageNumber++;
			super.startPage(page);
		}

		@Override protected void processTextPosition(TextPosition text) {
			if (glyphs.size() >= 200_000) {
				throw new IllegalArgumentException("Protocol page contains too much text");
			}
			glyphs.add(new Glyph(text.getXDirAdj(), text.getYDirAdj(),
					text.getWidthDirAdj(), text.getHeightDir(), text.getUnicode()));
			super.processTextPosition(text);
		}

		@Override protected void endPage(PDPage page) throws IOException {
			super.endPage(page);
			var grid = new GridReader(page);
			grid.processPage(page);
			consumer.accept(new Page(pageNumber, lines(glyphs), grid.tables(glyphs)));
		}
	}

	private record Edge(float x1, float y1, float x2, float y2) {
		float left() { return Math.min(x1, x2); }
		float right() { return Math.max(x1, x2); }
		float top() { return Math.min(y1, y2); }
		float bottom() { return Math.max(y1, y2); }
		boolean vertical() { return Math.abs(x1 - x2) < 1; }
		boolean touches(Edge other) {
			return left() <= other.right() + 2 && right() + 2 >= other.left()
					&& top() <= other.bottom() + 2 && bottom() + 2 >= other.top();
		}
	}

	private static final class GridReader extends PDFGraphicsStreamEngine {
		private final List<Edge> edges = new ArrayList<>();
		private final List<Edge> path = new ArrayList<>();
		private Point2D current;
		private Point2D start;

		GridReader(PDPage page) { super(page); }

		private void edge(Point2D a, Point2D b) {
			float x1 = (float) a.getX() - getPage().getCropBox().getLowerLeftX();
			float x2 = (float) b.getX() - getPage().getCropBox().getLowerLeftX();
			float y1 = getPage().getCropBox().getUpperRightY() - (float) a.getY();
			float y2 = getPage().getCropBox().getUpperRightY() - (float) b.getY();
			if ((Math.abs(x1 - x2) < 1 && Math.abs(y1 - y2) >= 6)
					|| (Math.abs(y1 - y2) < 1 && Math.abs(x1 - x2) >= 25)) {
				path.add(new Edge(x1, y1, x2, y2));
			}
		}

		@Override public void appendRectangle(Point2D a, Point2D b, Point2D c, Point2D d) {
			edge(a, b); edge(b, c); edge(c, d); edge(d, a);
			current = a; start = a;
		}
		@Override public void moveTo(float x, float y) { current = new Point2D.Float(x, y); start = current; }
		@Override public void lineTo(float x, float y) throws IOException {
			if (current == null) throw new IOException("Malformed PDF line without a starting point");
			var next = new Point2D.Float(x, y);
			edge(current, next); current = next;
		}
		@Override public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {
			current = new Point2D.Float(x3, y3);
		}
		@Override public Point2D getCurrentPoint() { return current; }
		@Override public void closePath() { if (current != null && start != null) edge(current, start); current = start; }
		@Override public void endPath() { path.clear(); }
		@Override public void strokePath() { edges.addAll(path); path.clear(); }
		@Override public void fillPath(int rule) { edges.addAll(path); path.clear(); }
		@Override public void fillAndStrokePath(int rule) { strokePath(); }
		@Override public void clip(int rule) { }
		@Override public void drawImage(PDImage image) { }
		@Override public void shadingFill(COSName name) { }

		List<Table> tables(List<Glyph> glyphs) {
			var pending = new ArrayList<>(edges);
			var result = new ArrayList<Table>();
			while (!pending.isEmpty()) {
				var group = new ArrayList<Edge>();
				group.add(pending.removeLast());
				boolean changed;
				do {
					changed = false;
					for (int i = pending.size() - 1; i >= 0; i--) {
						Edge edge = pending.get(i);
						if (group.stream().anyMatch(edge::touches)) {
							group.add(pending.remove(i));
							changed = true;
						}
					}
				} while (changed);
				var xs = coordinates(group.stream().filter(Edge::vertical).map(Edge::left).toList());
				var ys = coordinates(group.stream().filter(e -> !e.vertical()).map(Edge::top).toList());
				if (xs.size() < 3 || ys.size() < 3) continue;
				var rows = new ArrayList<List<String>>();
				for (int row = 0; row < ys.size() - 1; row++) {
					var cells = new ArrayList<String>();
					for (int column = 0; column < xs.size() - 1; column++) {
						float left = xs.get(column), right = xs.get(column + 1);
						float top = ys.get(row), bottom = ys.get(row + 1);
						var inside = glyphs.stream().filter(g -> g.x() + g.width() / 2 > left
								&& g.x() + g.width() / 2 < right
								&& g.y() - g.height() / 2 > top && g.y() - g.height() / 2 < bottom).toList();
						cells.add(String.join("\n", lines(inside).stream().map(Line::text).toList()));
					}
					rows.add(cells);
				}
				result.add(new Table(xs, ys, rows));
			}
			result.sort(Comparator.comparingDouble(Table::top));
			return result;
		}

		private static List<Float> coordinates(List<Float> values) {
			var result = new ArrayList<Float>();
			for (float value : values.stream().sorted().toList()) {
				if (result.isEmpty() || value - result.getLast() > 2) result.add(value);
			}
			return result;
		}
	}
}
