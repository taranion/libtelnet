/**
 *
 */
package org.prelle.telnet.mud;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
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
	
	private static enum ParseState {
		IDLE,
		VAR_NAME,
		VAR_VALUE,
		ARRAY_OPEN,
		ARRAY_VALUE

	}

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
		String data = new String(event.getData(), StandardCharsets.UTF_8);
		logger.log(Level.ERROR, "Subnegotiate for MSDP: "+ data);
		
		int[] values = event.getAsIntArray();
		StringBuffer keyBuf = new StringBuffer();
		StringBuffer valBuf = new StringBuffer();
		Map<String,Object> variables = new HashMap<>();
		List<String> arrayValues = null;
		ParseState state = ParseState.IDLE;
		int i=0;
		while (i<values.length) {
			int dat = values[i++];
			logger.log(Level.DEBUG, "MSDP: {0} = {1}", dat, (char)dat);
			switch (state) {
			case IDLE:
				if (dat==MSDP_VAR) {
					state = ParseState.VAR_NAME;
					keyBuf = new StringBuffer();
					valBuf = new StringBuffer();
				} else {
					logger.log(Level.WARNING, "Unexpected data in MSDP subnegotiation: {0}", dat);
				}
				
				break;
			case VAR_NAME:
				if (dat==MSDP_ARRAY_OPEN) {
					state = ParseState.ARRAY_OPEN;
					arrayValues = new ArrayList<>();
					valBuf = new StringBuffer();
				} else if (dat==MSDP_VAL) {
					state = ParseState.VAR_VALUE;
				} else {
					keyBuf.append((char)dat);
				}
				break;
			case VAR_VALUE:
				if (dat==MSDP_VAR) {
					// We have a new variable, store the previous one
					variables.put(keyBuf.toString(), valBuf.toString());
					keyBuf = new StringBuffer();
					valBuf = new StringBuffer();
					state = ParseState.VAR_NAME;
				} else if (dat==MSDP_ARRAY_OPEN) {
					state = ParseState.ARRAY_OPEN;
					arrayValues = new ArrayList<>();
					valBuf = new StringBuffer();
				} else {
					valBuf.append((char)dat);
				}
				break;
			case ARRAY_OPEN:
				// We start an array of MSDP_VAL <value> MSDP_VAL <value> ... MSDP_ARRAY_CLOSE
				if (dat==MSDP_VAL) {
					if (valBuf.length()>0) {
						arrayValues.add(valBuf.toString());
						valBuf = new StringBuffer();
					}
					state = ParseState.ARRAY_VALUE;
					valBuf = new StringBuffer();
				} else if (dat==MSDP_ARRAY_CLOSE) {
					// All arra< varibles read
					if (valBuf.length()>0) {
						arrayValues.add(valBuf.toString());
						valBuf.setLength(0);
					}
					variables.put(keyBuf.toString(), arrayValues);
					arrayValues = null;
					keyBuf = new StringBuffer();
					valBuf = new StringBuffer();
					state = ParseState.VAR_NAME;
				} else {
					valBuf.append((char)dat);
				}
				break;
			case ARRAY_VALUE:
				// We are reading values of an array, until we hit MSDP_ARRAY_CLOSE or MSDP_VAL (next value)
				if (dat==MSDP_VAL) {
					if (valBuf.length()>0) {
						arrayValues.add(valBuf.toString());
						valBuf = new StringBuffer();
					}
				} else if (dat==MSDP_ARRAY_CLOSE) {
					// All arra< varibles read
					if (valBuf.length()>0) {
						arrayValues.add(valBuf.toString());
						valBuf.setLength(0);
					}
					variables.put(keyBuf.toString(), arrayValues);
					arrayValues = null;
					keyBuf = new StringBuffer();
					valBuf = new StringBuffer();
					state = ParseState.VAR_NAME;
				} else {
					valBuf.append((char)dat);
				}
				break;
			default:
				logger.log(Level.WARNING, "Unexpected data in MSDP subnegotiation: {0} in state {1}", dat, state);
			}
		}
		if (keyBuf.length()>0) {
			variables.put(keyBuf.toString(), valBuf.toString());
		}
		logger.log(Level.INFO,"Received variables: {0}", variables);
		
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
