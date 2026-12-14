/**
 *
 */
package org.prelle.telnet.mud;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.function.Supplier;

import org.prelle.telnet.event.TelnetEvent;
import org.prelle.telnet.event.TelnetSubnegotiationEvent;
import org.prelle.telnet.option.CommunicationRole;
import org.prelle.telnet.option.TelnetOption;
import org.prelle.telnet.protocol.TelnetOptionEvent;
import org.prelle.telnet.protocol.TelnetOptionEventImpl;
import org.prelle.telnet.protocol.TelnetProtocol;

/**
 * https://tintin.mudhalla.net/protocols/MSDP/
 * @author prelle
 *
 */
public class MUDServerDataProtocol implements TelnetOption {

	protected final static Logger logger = System.getLogger("telnet.option.msdp");
	
	private static enum Command {
		LIST,
		REPORT,
		RESET,
		SEND,
		UNREPORT
	}

	public static class MSDPVariablesEvent extends TelnetOptionEventImpl {
		private Map<String,Object> data;
		public MSDPVariablesEvent(TelnetOption option, Map<String,Object> data) {
			super(option);
			this.data = data;
		}
		public MSDPVariablesEvent(Map<String,Object> data) {
			this(null, data);
		}
		public Map<String,Object> getData() { return data; }
		@Override
		public int getOptionCode() { return CODE; }
	}

	public static class MSDPSubscribeVariable extends TelnetOptionEventImpl {
		private List<String> variables;
		public MSDPSubscribeVariable(TelnetOption option, List<String> variables) {
			super(option);
			this.variables = variables;
		}
		public MSDPSubscribeVariable(List<String> variables) {
			this(null, variables);
		}
		public List<String> getVariables() { return variables; }
		@Override
		public int getOptionCode() { return CODE; }
		@Override
		public String toString() {
			return "MSDPSubscribeVariable[variables=" + variables + "]";
		}
	}
	
	public final static int CODE = 69;

	private final static int MSDP_VAR = 1;
	private final static int MSDP_VAL = 2;
	private final static int MSDP_TABLE_OPEN  = 3;
	private final static int MSDP_TABLE_CLOSE = 4;
	private final static int MSDP_ARRAY_OPEN  = 5;
	private final static int MSDP_ARRAY_CLOSE = 6;
	
	private Supplier<Map<String,String>> dataSupplier;
	private List<Command> supportedCommands = new ArrayList<>();
	
	//-------------------------------------------------------------------
	public MUDServerDataProtocol() {
	}
	
	//-------------------------------------------------------------------
	public MUDServerDataProtocol(Supplier<Map<String,String>> dataSupplier) {
		this.dataSupplier = dataSupplier;
	}

	//-------------------------------------------------------------------
	/**
	 * @see org.prelle.telnet.option.TelnetOption#getOptionCode()
	 */
	@Override
	public int getOptionCode() {
		return CODE;
	}
	@Override
	public String getName() { return "MSDP";}

	
	//-----------------------------------------------------------------
	/**
	 * Called from TelnetProtocol to learn if this handler will initiate communication or wait for the other side to do so.
	 * @param role Which role do we have in this negotiation
	 * @return TRUE if initiate() should be called.
	 */
	public boolean startNegotiationAs(CommunicationRole role) {
		return role==CommunicationRole.SERVER;
	}
	
	//-------------------------------------------------------------------
	/**
	 * @see org.prelle.telnet.option.TelnetOption#initiate(org.prelle.telnet.protocol.TelnetProtocol, org.prelle.telnet.option.CommunicationRole)
	 */
	@Override
	public void initiate(TelnetProtocol stack, CommunicationRole role) throws IOException {
		if (role==CommunicationRole.SERVER) {
			stack.sendResponse(stack.factory().createTelnetNegotiationEvent(ControlCode.WILL, getOptionCode()));
		}
	}
	
	//-----------------------------------------------------------------
	public boolean startSubNegotiationAs(CommunicationRole role) {
		return true;
	}

	//-------------------------------------------------------------------
	/**
	 * @see org.prelle.telnet.option.TelnetOption#handleSubnegotiation(int, int[], org.prelle.telnet.TelnetSocket, org.prelle.telnet.TelnetOutputStream)
	 */
	@Override
	public List<TelnetOptionEvent> handleSubnegotiation(TelnetSubnegotiationEvent event, TelnetProtocol stack) {
		logger.log(Level.DEBUG, "Subnegotiate for MSDP: {0}", new String(event.getData(), StandardCharsets.UTF_8));
		Map<String,Object> variables = parseVariables(event.getData());
		logger.log(Level.DEBUG,"Received variables: {0}", variables);
		
		if (variables.containsKey("COMMANDS")) {
			Object cmds = variables.get("COMMANDS");
			if (cmds instanceof List) {
				for (Object cmd : (List<?>)cmds) {
					if (cmd instanceof String) {
						try {
							supportedCommands.add(Command.valueOf((String)cmd));
						} catch (IllegalArgumentException e) {
							logger.log(Level.WARNING, "Unknown command received in MSDP: {0}", cmd);
						}
					}
				}
			}
		}
		
		return List.of(new MSDPVariablesEvent(this, variables));
	}

	//-------------------------------------------------------------------
	/**
	 * Parse the payload of an MSDP subnegotiation.
	 * <ul>
	 *   <li>Plain values become {@link String}s (decoded as UTF-8)</li>
	 *   <li><code>MSDP_TABLE_OPEN ... MSDP_TABLE_CLOSE</code> becomes a nested {@link Map}</li>
	 *   <li><code>MSDP_ARRAY_OPEN ... MSDP_ARRAY_CLOSE</code> becomes a {@link List}</li>
	 *   <li>A variable followed by several <code>MSDP_VAL</code> (shorthand array) becomes a {@link List}</li>
	 * </ul>
	 * Malformed input is skipped as far as possible instead of aborting.
	 * @param data Raw subnegotiation payload (without IAC SB MSDP / IAC SE)
	 * @return Variables in order of appearance
	 */
	public static Map<String,Object> parseVariables(byte[] data) {
		if (data == null) {
			return new LinkedHashMap<>();
		}
		MSDPParser parser = new MSDPParser(data);
		return parser.parseTable(-1);
	}

	//-------------------------------------------------------------------
	private static class MSDPParser {
		private final byte[] data;
		private int pos;

		MSDPParser(byte[] data) {
			this.data = data;
		}

		private int peek() {
			return (pos < data.length) ? (data[pos] & 0xFF) : -1;
		}

		private static boolean isControl(int b) {
			return b >= MSDP_VAR && b <= MSDP_ARRAY_CLOSE;
		}

		/** Read text until the next control byte */
		private String readString() {
			int start = pos;
			while (pos < data.length && !isControl(data[pos] & 0xFF)) {
				pos++;
			}
			return new String(data, start, pos - start, StandardCharsets.UTF_8);
		}

		/**
		 * Parse VAR/VAL pairs until the given end marker (or end of data for -1)
		 */
		Map<String,Object> parseTable(int endMarker) {
			Map<String,Object> table = new LinkedHashMap<>();
			while (pos < data.length) {
				int b = peek();
				if (b == endMarker) {
					pos++;
					return table;
				}
				if (b != MSDP_VAR) {
					logger.log(Level.WARNING, "Unexpected byte {0} in MSDP data at position {1} - skipped", b, pos);
					pos++;
					continue;
				}
				pos++;
				String name = readString();
				List<Object> values = new ArrayList<>();
				while (peek() == MSDP_VAL) {
					pos++;
					values.add(parseValue());
				}
				Object value = switch (values.size()) {
					case 0 -> "";
					case 1 -> values.get(0);
					default -> values;
				};
				table.put(name, value);
			}
			if (endMarker != -1) {
				logger.log(Level.WARNING, "MSDP table not closed");
			}
			return table;
		}

		Object parseValue() {
			int b = peek();
			if (b == MSDP_TABLE_OPEN) {
				pos++;
				return parseTable(MSDP_TABLE_CLOSE);
			}
			if (b == MSDP_ARRAY_OPEN) {
				pos++;
				List<Object> list = new ArrayList<>();
				while (pos < data.length) {
					int c = peek();
					if (c == MSDP_ARRAY_CLOSE) {
						pos++;
						return list;
					}
					if (c == MSDP_VAL) {
						pos++;
						list.add(parseValue());
					} else {
						logger.log(Level.WARNING, "Unexpected byte {0} in MSDP array at position {1} - skipped", c, pos);
						pos++;
					}
				}
				logger.log(Level.WARNING, "MSDP array not closed");
				return list;
			}
			return readString();
		}
	}

	//-----------------------------------------------------------------
	/**
	 * Called after the use of a option has been confirmed
	 * @return TRUE when answers to a subnegotiation are expected
	 */
	@Override
	public boolean negotiateDetails(TelnetProtocol stack, CommunicationRole role) {
		logger.log(Level.INFO, "Start subnegotiation as {0}", role);
		if (role==CommunicationRole.SERVER) {
			Map<String,String> data = dataSupplier.get();
			StringBuilder buf = new StringBuilder();
			for (Entry<String,String> entry : data.entrySet()) {
				buf.append((char)MSDP_VAR);
				buf.append(entry.getKey());
				buf.append((char)MSDP_VAL);
				buf.append(entry.getValue());
			}
			stack.sendResponse( stack.factory().createTelnetSubnegotiationEvent(getOptionCode(), buf.toString().getBytes(StandardCharsets.UTF_8)) );
		} else {
			StringBuilder buf = new StringBuilder();
			buf.append((char)MSDP_VAR);
			buf.append("LIST");
			buf.append((char)MSDP_VAL);
			buf.append("SENDABLE_VARIABLES");
			
			buf.append((char)MSDP_VAR);
			buf.append("LIST");
			buf.append((char)MSDP_VAL);
			buf.append("REPORTABLE_VARIABLES");
			
			buf.append((char)MSDP_VAR);
			buf.append("LIST");
			buf.append((char)MSDP_VAL);
			buf.append("COMMANDS");

			stack.sendResponse( stack.factory().createTelnetSubnegotiationEvent(getOptionCode(), buf.toString().getBytes(StandardCharsets.UTF_8)) );
			
		}
		return false;
	}

	//-----------------------------------------------------------------
	@Override
	public List<TelnetEvent> handleOutbound(TelnetOptionEvent event, TelnetProtocol stack) {
		if (event instanceof MSDPSubscribeVariable sub) {
			if (sub.getVariables() != null && !sub.getVariables().isEmpty()) {
				StringBuilder buf = new StringBuilder();
				buf.append((char) MSDP_VAR);
				buf.append("REPORT");
				for (String varName : sub.getVariables()) {
					buf.append((char) MSDP_VAL);
					buf.append(varName);
				}
				return List.of(stack.factory().createTelnetSubnegotiationEvent(getOptionCode(), buf.toString().getBytes(StandardCharsets.UTF_8)));
			}
		}
		return List.of();
	}

}
