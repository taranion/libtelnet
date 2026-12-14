package org.prelle.telnet.mud;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

public class MSDPParserTest {

	private final static int VAR = 1, VAL = 2, TABLE_OPEN = 3, TABLE_CLOSE = 4, ARRAY_OPEN = 5, ARRAY_CLOSE = 6;

	/** Build payload from ints (control bytes) and strings (UTF-8 text) */
	private static byte[] msdp(Object... parts) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (Object p : parts) {
			if (p instanceof Integer i) out.write(i);
			else out.writeBytes(p.toString().getBytes(StandardCharsets.UTF_8));
		}
		return out.toByteArray();
	}

	@Test
	public void testSimpleValues() {
		Map<String, Object> vars = MUDServerDataProtocol.parseVariables(msdp(VAR, "ROOM_VNUM", VAL, "460", VAR, "ROOM_NAME", VAL, "Basic Gameplay"));
		assertEquals("460", vars.get("ROOM_VNUM"));
		assertEquals("Basic Gameplay", vars.get("ROOM_NAME"));
	}

	@Test
	public void testTable() {
		// As observed: ROOM_EXITS {up: O, down: O}
		Map<String, Object> vars = MUDServerDataProtocol.parseVariables(msdp(
				VAR, "ROOM_EXITS", VAL, TABLE_OPEN, VAR, "up", VAL, "O", VAR, "down", VAL, "O", TABLE_CLOSE));
		assertEquals(1, vars.size(), "Table entries must not leak to top level");
		Map<?, ?> exits = assertInstanceOf(Map.class, vars.get("ROOM_EXITS"));
		assertEquals("O", exits.get("up"));
		assertEquals("O", exits.get("down"));
	}

	@Test
	public void testNestedTableAndArray() {
		Map<String, Object> vars = MUDServerDataProtocol.parseVariables(msdp(
				VAR, "ROOM", VAL, TABLE_OPEN,
					VAR, "VNUM", VAL, "6008",
					VAR, "EXITS", VAL, TABLE_OPEN, VAR, "n", VAL, "6011", TABLE_CLOSE,
				TABLE_CLOSE,
				VAR, "REPORTABLE_VARIABLES", VAL, ARRAY_OPEN, VAL, "HEALTH", VAL, "ROOM", ARRAY_CLOSE,
				VAR, "AFTER", VAL, "x"));
		Map<?, ?> room = assertInstanceOf(Map.class, vars.get("ROOM"));
		assertEquals("6008", room.get("VNUM"));
		assertEquals("6011", ((Map<?, ?>) room.get("EXITS")).get("n"));
		assertEquals(List.of("HEALTH", "ROOM"), vars.get("REPORTABLE_VARIABLES"));
		assertEquals("x", vars.get("AFTER"));
	}

	@Test
	public void testShorthandArrayAndEmpty() {
		Map<String, Object> vars = MUDServerDataProtocol.parseVariables(msdp(VAR, "LIST", VAL, "a", VAL, "b", VAR, "EMPTY", VAL, VAR, "NOVAL"));
		assertEquals(List.of("a", "b"), vars.get("LIST"));
		assertEquals("", vars.get("EMPTY"));
		assertEquals("", vars.get("NOVAL"));
	}

	@Test
	public void testUTF8() {
		Map<String, Object> vars = MUDServerDataProtocol.parseVariables(msdp(VAR, "ROOM_NAME", VAL, "Große Halle ✦"));
		assertEquals("Große Halle ✦", vars.get("ROOM_NAME"));
	}

	@Test
	public void testUnclosedTableDoesNotFail() {
		Map<String, Object> vars = MUDServerDataProtocol.parseVariables(msdp(VAR, "ROOM_EXITS", VAL, TABLE_OPEN, VAR, "n", VAL, "1"));
		assertEquals("1", ((Map<?, ?>) vars.get("ROOM_EXITS")).get("n"));
	}
}
