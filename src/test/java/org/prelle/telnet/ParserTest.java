package org.prelle.telnet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.prelle.telnet.event.DataEvent;
import org.prelle.telnet.event.TelnetEvent;
import org.prelle.telnet.event.TelnetParserListener;
import org.prelle.telnet.event.internal.DataEventImpl;
import org.prelle.telnet.event.internal.TelnetCommandImpl;
import org.prelle.telnet.event.internal.TelnetNegotiationEventImpl;
import org.prelle.telnet.parser.TelnetConstants;
import org.prelle.telnet.parser.TelnetDecoder;

/**
 * 
 */
class ParserTest {

	/**
	 * @throws java.lang.Exception
	 */
	@BeforeAll
	static void setUpBeforeClass() throws Exception {
	}
	

	//-------------------------------------------------------------------
	/**
	 * @throws java.lang.Exception
	 */
	@BeforeEach
	void setUp() throws Exception {
	}

	//-------------------------------------------------------------------
	@Test
	void testWithoutANSISeparator() throws IOException {
		String text = "Hellö World";
		ByteArrayOutputStream baos = new ByteArrayOutputStream();
		baos.write(TelnetConstants.ControlCode.IAC.code());
		baos.write(TelnetConstants.ControlCode.DO.code());
		baos.write(1);
		baos.write(text.getBytes(StandardCharsets.UTF_8));
		baos.write(TelnetConstants.ControlCode.IAC.code());
		baos.write(TelnetConstants.ControlCode.GA.code());
		baos.write(65);
		
		byte[] data = baos.toByteArray();
		
		List<TelnetEvent> commandsReceived = new ArrayList<>();
		TelnetParserListener listener = new TelnetParserListener() {
			@Override
			public void onTelnetEvent(TelnetEvent event) { commandsReceived.add(event); }
		};
		TelnetDecoder parser = new TelnetDecoder(listener);
		// Test push processing
		parser.process(data);
		// Should have 4 events
		assertEquals(4, commandsReceived.size(), "Expected 4 events, but got "+commandsReceived);
		assertEquals( TelnetNegotiationEventImpl.class, commandsReceived.get(0).getClass());
		assertEquals(              DataEventImpl.class, commandsReceived.get(1).getClass());
		assertEquals(          TelnetCommandImpl.class, commandsReceived.get(2).getClass());
		assertEquals(              DataEventImpl.class, commandsReceived.get(3).getClass());
	}

	//-------------------------------------------------------------------
	@Test
	void testWithANSISeparator() throws IOException {
		String text = "Hellö World";
		ByteArrayOutputStream baos = new ByteArrayOutputStream();
		baos.write(TelnetConstants.ControlCode.IAC.code());
		baos.write(TelnetConstants.ControlCode.DO.code());
		baos.write(1);
		baos.write(text.getBytes(StandardCharsets.UTF_8));
		baos.write(TelnetConstants.ControlCode.IAC.code());
		baos.write(TelnetConstants.ControlCode.GA.code());
		baos.write(65);
		
		byte[] data = baos.toByteArray();
		System.out.println("Data length: " + data.length);
		
		List<TelnetEvent> commandsReceived = new ArrayList<>();
		TelnetParserListener listener = new TelnetParserListener() {
			@Override
			public void onTelnetEvent(TelnetEvent event) { commandsReceived.add(event); }
		};
		TelnetDecoder parser = new TelnetDecoder(listener);
		parser.setSendGoAheadAsANSISepator(true);
		// Test push processing
		parser.process(data);
		
		// Should have 
		// 1. TelnetNegotiationEvent for IAC DO 1
		// 2. DataEvent for "Hellö World" + RS
		// 3. DataEvent for 'A'
		assertEquals(3, commandsReceived.size(), "Telnet GA not converted to data or not two data events: "+commandsReceived);
	}

	//-------------------------------------------------------------------
	/**
	 * Verify that a Telnet command sequence (IAC DO 1) is not treated as data
	 * and that a doubled IAC (255,255) in the data is converted to a single
	 * data byte 255.
	 */
	@Test
	void testIACCommandIgnoredAndDoubledIACDecoded() throws IOException {
		ByteArrayOutputStream baos = new ByteArrayOutputStream();
		// Send a telnet command sequence that should NOT become data
		baos.write(TelnetConstants.ControlCode.IAC.code());
		baos.write(TelnetConstants.ControlCode.DO.code());
		baos.write(1);
		// Then send data: 'A', doubled IAC (-> single 255), 'B'
		baos.write((int) 'A');
		baos.write(255); // IAC as data (escaped)
		baos.write(255); // IAC as data (escaped)
		baos.write((int) 'B');

		byte[] data = baos.toByteArray();
		List<TelnetEvent> commandsReceived = new ArrayList<>();
		TelnetParserListener listener = new TelnetParserListener() {
			@Override
			public void onTelnetEvent(TelnetEvent event) { commandsReceived.add(event); }
		};
		TelnetDecoder parser = new TelnetDecoder(listener);
		// Test push processing
		parser.process(data);
		// Should have 4 events
		assertEquals(2, commandsReceived.size(), "Expected two events but got "+commandsReceived);
		assertEquals( TelnetNegotiationEventImpl.class, commandsReceived.get(0).getClass());
		assertEquals(              DataEventImpl.class, commandsReceived.get(1).getClass());
		
		DataEvent dataEvent = (DataEvent) commandsReceived.get(1);
		assertEquals(3, dataEvent.getData().length);
	}

	//-------------------------------------------------------------------
	/**
	 * Verify that multibyte UTF-8 data is preserved and that an escaped IAC
	 * (255,255) inside the data is decoded to a single 255 byte.
	 */
	@Test
	void testMultibyteUtf8WithEscapedIAC() throws IOException {
		String part1 = "Hellö 世界"; // contains multibyte characters
		String part2 = "End";
		ByteArrayOutputStream baos = new ByteArrayOutputStream();
		// a leading telnet command that should be filtered out
		baos.write(TelnetConstants.ControlCode.IAC.code());
		baos.write(TelnetConstants.ControlCode.DO.code());
		baos.write(1);
		// write multibyte text
		baos.write(part1.getBytes(StandardCharsets.UTF_8));
		// escaped IAC -> should become single 255 in data
		baos.write(255);
		baos.write(255);
		// trailing ASCII
		baos.write(part2.getBytes(StandardCharsets.UTF_8));

		byte[] data = baos.toByteArray();
		List<TelnetEvent> commandsReceived = new ArrayList<>();
		TelnetParserListener listener = new TelnetParserListener() {
			@Override
			public void onTelnetEvent(TelnetEvent event) { commandsReceived.add(event); }
		};
		TelnetDecoder parser = new TelnetDecoder(listener);
		// Test push processing
		parser.process(data);
		// Should have 4 events
		assertEquals(2, commandsReceived.size(), "Expected two events but got "+commandsReceived);
		assertEquals( TelnetNegotiationEventImpl.class, commandsReceived.get(0).getClass());
		assertEquals(              DataEventImpl.class, commandsReceived.get(1).getClass());
		
		DataEvent dataEvent = (DataEvent) commandsReceived.get(1);
		int expected = part1.getBytes(StandardCharsets.UTF_8).length + 1 + part2.getBytes(StandardCharsets.UTF_8).length;
		assertEquals(expected, dataEvent.getData().length);
	}

	@Test
	void testEncodeMSDPSubscribeVariable() {
		org.prelle.telnet.mud.MUDServerDataProtocol msdp = new org.prelle.telnet.mud.MUDServerDataProtocol();
		org.prelle.telnet.protocol.TelnetProtocol protocol = org.prelle.telnet.protocol.TelnetProtocol.builder(org.prelle.telnet.option.CommunicationRole.CLIENT)
				.withListener(new org.prelle.telnet.protocol.TelnetProtocolListener() {
					@Override
					public void onTelnetEvent(TelnetEvent event) {}
					@Override
					public void telnetReady() {}
					@Override
					public void optionStateChanged(org.prelle.telnet.option.TelnetOption extension, boolean active) {}
				})
				.withOptions(msdp)
				.build();

		org.prelle.telnet.mud.MUDServerDataProtocol.MSDPSubscribeVariable sub = 
				new org.prelle.telnet.mud.MUDServerDataProtocol.MSDPSubscribeVariable(List.of("ROOM", "ROOM_NAME", "ROOM_VNUM"));
		List<byte[]> encoded = protocol.encode(sub);

		assertNotNull(encoded);
		assertEquals(1, encoded.size());
		byte[] bytes = encoded.get(0);

		// IAC (255) SB (250) 69 MSDP_VAR (1) "REPORT" MSDP_VAL (2) "ROOM" ... IAC (255) SE (240)
		assertEquals((byte) 255, bytes[0]);
		assertEquals((byte) 250, bytes[1]);
		assertEquals((byte) 69, bytes[2]);

		String payload = new String(bytes, 3, bytes.length - 5, StandardCharsets.UTF_8);
		assertEquals("\u0001REPORT\u0002ROOM\u0002ROOM_NAME\u0002ROOM_VNUM", payload);

		assertEquals((byte) 255, bytes[bytes.length - 2]);
		assertEquals((byte) 240, bytes[bytes.length - 1]);
	}

}
