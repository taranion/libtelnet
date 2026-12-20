package org.prelle.telnet.mud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.prelle.telnet.mud.MUDServerStatusProtocol.MSSPDataEvent;

public class MSSPParserTest {

	private static final int VAR = MUDServerStatusProtocol.MSSP_VAR;
	private static final int VAL = MUDServerStatusProtocol.MSSP_VAL;

	private static byte[] mssp(Object... parts) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (Object p : parts) {
			if (p instanceof Integer i) out.write(i);
			else out.writeBytes(p.toString().getBytes(StandardCharsets.UTF_8));
		}
		return out.toByteArray();
	}

	@Test
	public void testParsesFromIndexZeroWithUtf8AndMultiValue() {
		byte[] payload = mssp(
				VAR, "NAME", VAL, "M\u00e4rchenMUD",
				VAR, "PORT", VAL, "23", VAL, "4000",
				VAR, "CRAWL DELAY", VAL, "5",
				VAR, "GENRE", VAL, "Horror",
				VAR, "GENRE", VAL, "Fantasy"
		);

		Map<String, List<String>> multi = MUDServerStatusProtocol.parseVariables(payload);
		Map<String, String> flat = MUDServerStatusProtocol.flatten(multi);

		assertEquals(List.of("M\u00e4rchenMUD"), multi.get("NAME"));
		assertEquals("M\u00e4rchenMUD", flat.get("NAME"));
		assertEquals(List.of("23", "4000"), multi.get("PORT"));
		assertEquals("4000", flat.get("PORT"));
		assertEquals("5", flat.get("CRAWL_DELAY"));
		assertEquals(List.of("Horror", "Fantasy"), multi.get("GENRE"));
		assertEquals("Fantasy", flat.get("GENRE"));
	}

	@Test
	public void testStripsNulAndStopsAtIac() {
		byte[] payload = mssp(
				VAR, "GENRE", VAL, "Sci", 0, "ence Fiction",
				255, 240,
				VAR, "IGNORED", VAL, "after"
		);

		Map<String, List<String>> multi = MUDServerStatusProtocol.parseVariables(payload);
		assertEquals(List.of("Science Fiction"), multi.get("GENRE"));
		assertTrue(!multi.containsKey("IGNORED"));
	}

	@Test
	public void testEventExposesBothFlatAndMultiData() {
		Map<String, List<String>> multi = Map.of("PORT", List.of("23", "4000"));
		MSSPDataEvent ev = new MSSPDataEvent(new MUDServerStatusProtocol(), MUDServerStatusProtocol.flatten(multi), multi);
		assertEquals("4000", ev.getData().get("PORT"));
		assertEquals(List.of("23", "4000"), ev.getMultiData().get("PORT"));
	}
}
