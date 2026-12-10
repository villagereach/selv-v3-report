/*
 * This program is part of the OpenLMIS logistics management information system platform software.
 * Copyright © 2017 VillageReach
 *
 * This program is free software: you can redistribute it and/or modify it under the terms
 * of the GNU Affero General Public License as published by the Free Software Foundation, either
 * version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU Affero General Public License for more details. You should have received a copy of
 * the GNU Affero General Public License along with this program. If not, see
 * http://www.gnu.org/licenses.  For additional information contact info@OpenLMIS.org.
 */

package org.openlmis.selv.report.service;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Date;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperFillManager;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.JasperReport;
import net.sf.jasperreports.engine.SimpleJasperReportsContext;
import net.sf.jasperreports.engine.data.JRMapCollectionDataSource;
import org.junit.Test;
import org.openlmis.selv.report.utils.JasperReportDeserializer;

/**
 * Checks how the SELV stock card print (SELV3-879) shows a reason, a source and a destination
 * together with their free text. The template lives in the database, so the test reads the
 * compiled template from the newest migration that sets it - the jrxml in the repository is only
 * its source and is not what the service fills.
 */
public class SelvStockCardTemplateTest {
  private static final String TEMPLATE_ID = "e67b09ad-4cc6-4fd7-83f8-f33e7aea060a";
  private static final Path MIGRATIONS = Paths.get("src/main/resources/db/migration");
  // the blob is matched together with the template id, so a migration that sets several
  // templates cannot hand over the blob of another one
  private static final String BLOB = "'\\\\x([0-9a-f]+)'";
  private static final List<Pattern> TEMPLATE_DATA = Arrays.asList(
      Pattern.compile("VALUES\\s*\\(\\s*'" + TEMPLATE_ID + "'\\s*,\\s*" + BLOB,
          Pattern.CASE_INSENSITIVE),
      Pattern.compile("SET\\s+data\\s*=\\s*" + BLOB + "\\s*WHERE\\s+id\\s*=\\s*'"
          + TEMPLATE_ID + "'", Pattern.CASE_INSENSITIVE));
  private static final List<String> FIELDS = Arrays.asList("source", "destination", "reason");
  private static final String NAME = "Name";
  private static final String FREE_TEXT = "free text";

  @Test
  public void shouldSeparateNameAndFreeTextWithColonAndSpace() throws Exception {
    assertPrints(NAME, FREE_TEXT, field -> field + " " + NAME + ": " + field + " " + FREE_TEXT);
  }

  @Test
  public void shouldPrintOnlyNameWhenFreeTextIsEmptyOrMissing() throws Exception {
    assertPrints(NAME, "", field -> field + " " + NAME);
    assertPrints(NAME, null, field -> field + " " + NAME);
  }

  @Test
  public void shouldPrintOnlyFreeTextWhenNameIsMissing() throws Exception {
    assertPrints(null, FREE_TEXT, field -> field + " " + FREE_TEXT);
    assertPrints("", FREE_TEXT, field -> field + " " + FREE_TEXT);
  }

  private void assertPrints(String name, String freeText, Function<String, String> expected)
      throws Exception {
    List<String> texts = fill(line(name, freeText));

    for (String field : FIELDS) {
      String text = expected.apply(field);
      assertTrue("expected '" + text + "' in " + texts, texts.contains(text));
    }
    for (String text : texts) {
      assertFalse(text, text.startsWith(":") || text.endsWith(":") || text.contains(" : "));
      assertFalse(text, text.contains("null"));
    }
  }

  private JasperReport stockCardTemplate() throws Exception {
    List<Path> migrations;
    try (Stream<Path> files = Files.list(MIGRATIONS)) {
      migrations = files.sorted().collect(Collectors.toList());
    }

    String hex = null;
    for (Path migration : migrations) {
      String sql = new String(Files.readAllBytes(migration), StandardCharsets.UTF_8);
      for (Pattern pattern : TEMPLATE_DATA) {
        Matcher data = pattern.matcher(sql);
        while (data.find()) {
          hex = data.group(1);
        }
      }
    }
    assertNotNull("no migration sets the stock card template", hex);

    byte[] bytes = new byte[hex.length() / 2];
    for (int i = 0; i < bytes.length; i++) {
      bytes[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
    }
    return new JasperReportDeserializer().deserialize(bytes);
  }

  private List<String> fill(Map<String, ?> line) throws Exception {
    Map<String, Object> params = new HashMap<>();
    params.put("decimalFormat", new DecimalFormat());
    params.put("dateFormat", "dd/MM/yyyy");
    params.put("dateTimeFormat", "dd/MM/yyyy HH:mm:ss");
    params.put("imagesDirectory", "images/");

    // the test JVM may not have the fonts the template names
    SimpleJasperReportsContext context = new SimpleJasperReportsContext();
    context.setProperty("net.sf.jasperreports.awt.ignore.missing.font", "true");
    List<Map<String, ?>> lines = new ArrayList<>();
    lines.add(line);
    JasperPrint print = JasperFillManager.getInstance(context)
        .fill(stockCardTemplate(), params, new JRMapCollectionDataSource(lines));

    List<String> texts = new ArrayList<>();
    for (JRPrintPage page : print.getPages()) {
      collectTexts(page.getElements(), texts);
    }
    return texts;
  }

  private void collectTexts(List<JRPrintElement> elements, List<String> texts) {
    for (JRPrintElement element : elements) {
      if (element instanceof JRPrintText) {
        String text = ((JRPrintText) element).getFullText();
        texts.add(text == null ? "" : text.trim());
      } else if (element instanceof JRPrintFrame) {
        collectTexts(((JRPrintFrame) element).getElements(), texts);
      }
    }
  }

  private Map<String, ?> line(String name, String freeText) {
    Map<String, Object> line = new HashMap<>();
    line.put("productName", "BCG");
    line.put("lotCode", "LOT-1");
    line.put("expirationDate", Date.valueOf("2027-06-30"));
    line.put("stockOnHand", 100);
    line.put("occurredDate", Date.valueOf("2026-12-01"));
    line.put("quantity", 10);
    for (String field : FIELDS) {
      line.put(field + "Name", name == null || name.isEmpty() ? name : field + " " + name);
      line.put(field + "FreeText", freeText == null || freeText.isEmpty()
          ? freeText : field + " " + freeText);
    }
    return line;
  }
}
