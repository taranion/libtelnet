/**
 *
 */
package org.prelle.telnet.mud;

import java.io.ByteArrayOutputStream;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.function.Supplier;

import org.prelle.telnet.event.TelnetSubnegotiationEvent;
import org.prelle.telnet.option.CommunicationRole;
import org.prelle.telnet.option.TelnetOption;
import org.prelle.telnet.protocol.TelnetOptionEvent;
import org.prelle.telnet.protocol.TelnetOptionEventImpl;
import org.prelle.telnet.protocol.TelnetProtocol;

/**
 * MUD Server Status Protocol (MSSP, Telnet Option 70).
 * https://mudstandards.org/mud/mssp
 * @author prelle
 *
 */
public class MUDServerStatusProtocol implements TelnetOption {

	protected final static Logger logger = System.getLogger("telnet.option.mssp");

	public static class MSSPDataEvent extends TelnetOptionEventImpl {
		private final Map<String,String> data;
		private final Map<String,List<String>> multiData;

		public MSSPDataEvent(TelnetOption option, Map<String,String> data) {
			super(option);
			this.data = data != null ? Collections.unmodifiableMap(new LinkedHashMap<>(data)) : Map.of();
			Map<String,List<String>> multi = new LinkedHashMap<>();
			for (Entry<String,String> entry : this.data.entrySet()) {
				multi.put(entry.getKey(), List.of(entry.getValue()));
			}
			this.multiData = Collections.unmodifiableMap(multi);
		}

		public MSSPDataEvent(TelnetOption option, Map<String,String> data, Map<String,List<String>> multiData) {
			super(option);
			this.data = data != null ? Collections.unmodifiableMap(new LinkedHashMap<>(data)) : Map.of();
			this.multiData = multiData != null ? Collections.unmodifiableMap(multiData) : Map.of();
		}

		/**
		 * @return Single-value view keeping the last (default) value per variable
		 */
		public Map<String,String> getData() { return data; }

		/**
		 * @return All reported values per variable, ordered from least to most relevant
		 */
		public Map<String,List<String>> getMultiData() { return multiData; }
	}

	public final static int CODE = 70;

	public final static int MSSP_VAR = 1;
	public final static int MSSP_VAL = 2;

	private Supplier<Map<String,String>> dataSupplier;

	//-------------------------------------------------------------------
	public MUDServerStatusProtocol() {
	}

	//-------------------------------------------------------------------
	public MUDServerStatusProtocol(Supplier<Map<String,String>> dataSupplier) {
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
	public String getName() { return "MSSP"; }

	//-------------------------------------------------------------------
	/**
	 * Parse the body of an {@code IAC SB MSSP ... IAC SE} subnegotiation
	 * (starting at byte index 0, directly after option code {@code 70}).
	 * <p>
	 * Decodes UTF-8 strings, handles repeated variables and multiple
	 * {@code MSSP_VAL} entries per variable, normalizes variable names to
	 * upper case with spaces replaced by underscores, strips NUL bytes,
	 * and handles escaped {@code IAC IAC} bytes.
	 */
	public static Map<String,List<String>> parseVariables(byte[] payload) {
		if (payload == null || payload.length == 0) {
			return Map.of();
		}

		Map<String,List<String>> result = new LinkedHashMap<>();
		ByteArrayOutputStream keyBuf = new ByteArrayOutputStream();
		ByteArrayOutputStream valBuf = new ByteArrayOutputStream();
		String currentKey = null;
		boolean hasVal = false;
		int mode = -1;

		for (int i = 0; i < payload.length; i++) {
			int dat = payload[i] & 0xFF;
			if (dat == IAC) {
				if (i + 1 < payload.length && (payload[i + 1] & 0xFF) == IAC) {
					// Escaped literal 0xFF
					i++;
				} else {
					// End of list
					break;
				}
			}

			switch (dat) {
			case MSSP_VAR:
				if (mode == MSSP_VAL && currentKey != null) {
					addValue(result, currentKey, decode(valBuf));
					valBuf.reset();
					hasVal = false;
				} else if (mode == MSSP_VAR) {
					currentKey = finishKey(keyBuf);
				} else if (currentKey != null && hasVal) {
					addValue(result, currentKey, decode(valBuf));
					valBuf.reset();
					hasVal = false;
				}
				keyBuf.reset();
				currentKey = null;
				mode = MSSP_VAR;
				break;
			case MSSP_VAL:
				if (mode == MSSP_VAR) {
					currentKey = finishKey(keyBuf);
					keyBuf.reset();
				} else if (mode == MSSP_VAL && currentKey != null) {
					addValue(result, currentKey, decode(valBuf));
				}
				valBuf.reset();
				hasVal = true;
				mode = MSSP_VAL;
				break;
			case 0:
				// NUL bytes are disallowed in MSSP variables and values
				break;
			default:
				if (mode == MSSP_VAR) {
					keyBuf.write(dat);
				} else if (mode == MSSP_VAL) {
					valBuf.write(dat);
				}
				break;
			}
		}

		// Flush trailing variable/value
		if (mode == MSSP_VAL && currentKey != null) {
			addValue(result, currentKey, decode(valBuf));
		} else if (mode == MSSP_VAR) {
			String key = finishKey(keyBuf);
			if (key != null && !key.isEmpty()) {
				result.computeIfAbsent(key, k -> new ArrayList<>());
			}
		}

		Map<String,List<String>> immutable = new LinkedHashMap<>();
		for (Entry<String,List<String>> entry : result.entrySet()) {
			if (!entry.getValue().isEmpty()) {
				immutable.put(entry.getKey(), List.copyOf(entry.getValue()));
			}
		}
		return Collections.unmodifiableMap(immutable);
	}

	//-------------------------------------------------------------------
	/**
	 * Convert multi-value MSSP variables into a single-value map keeping the
	 * last (default/most relevant) value per variable.
	 */
	public static Map<String,String> flatten(Map<String,List<String>> multiData) {
		if (multiData == null || multiData.isEmpty()) {
			return Map.of();
		}
		Map<String,String> flat = new LinkedHashMap<>();
		for (Entry<String,List<String>> entry : multiData.entrySet()) {
			List<String> values = entry.getValue();
			if (values != null && !values.isEmpty()) {
				flat.put(entry.getKey(), values.get(values.size() - 1));
			}
		}
		return Collections.unmodifiableMap(flat);
	}

	//-------------------------------------------------------------------
	private static String finishKey(ByteArrayOutputStream keyBuf) {
		String key = decode(keyBuf).trim();
		return key.isEmpty() ? null : key.toUpperCase(Locale.ROOT).replace(' ', '_');
	}

	//-------------------------------------------------------------------
	private static void addValue(Map<String,List<String>> target, String key, String value) {
		if (key == null || key.isEmpty()) return;
		target.computeIfAbsent(key, k -> new ArrayList<>()).add(value);
	}

	//-------------------------------------------------------------------
	private static String decode(ByteArrayOutputStream buf) {
		return buf.toString(StandardCharsets.UTF_8);
	}

	//-------------------------------------------------------------------
	/**
	 * @see org.prelle.telnet.option.TelnetOption#handleSubnegotiation(TelnetSubnegotiationEvent, TelnetProtocol)
	 */
	@Override
	public List<TelnetOptionEvent> handleSubnegotiation(TelnetSubnegotiationEvent event, TelnetProtocol stack) {
		Map<String,List<String>> multi = parseVariables(event.getData());
		Map<String,String> flat = flatten(multi);
		logger.log(Level.DEBUG, "MSSP done ({0} variables): {1}", flat.size(), multi);
		return List.of(new MSSPDataEvent(this, flat, multi));
	}

	//-----------------------------------------------------------------
	/**
	 * Called after the use of a option has been confirmed
	 * @return TRUE when answers to a subnegotiation are expected
	 */
	@Override
	public boolean negotiateDetails(TelnetProtocol stack, CommunicationRole role) {
		if (dataSupplier == null) {
			return false;
		}
		Map<String,String> data = dataSupplier.get();
		if (data == null || data.isEmpty()) {
			return false;
		}
		ByteArrayOutputStream buf = new ByteArrayOutputStream();
		for (Entry<String,String> entry : data.entrySet()) {
			buf.write(MSSP_VAR);
			buf.writeBytes(entry.getKey().getBytes(StandardCharsets.UTF_8));
			buf.write(MSSP_VAL);
			buf.writeBytes(entry.getValue().getBytes(StandardCharsets.UTF_8));
		}
		stack.sendResponse( stack.factory().createTelnetSubnegotiationEvent(getOptionCode(), buf.toByteArray()) );
		return false;
	}

}
