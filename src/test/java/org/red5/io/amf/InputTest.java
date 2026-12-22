package org.red5.io.amf;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.mina.core.buffer.IoBuffer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.red5.compatibility.flex.messaging.messages.AcknowledgeMessageExt;
import org.red5.compatibility.flex.messaging.messages.AsyncMessageExt;
import org.red5.compatibility.flex.messaging.messages.CommandMessageExt;
import org.red5.compatibility.flex.messaging.messages.RemotingMessage;
import org.red5.io.object.Deserializer;
import org.red5.io.object.Serializer;
import org.red5.io.utils.ObjectMap;

import io.antmedia.test.UnitTestBase;

@Tag("fast")
public class InputTest extends UnitTestBase<Input> {

	public static class ProbeGadget {
		static final AtomicBoolean INSTANTIATED = new AtomicBoolean(false);

		public ProbeGadget() {
			INSTANTIATED.set(true);
		}
	}

	@BeforeEach
	void resetProbe() throws Exception {
		ProbeGadget.INSTANTIATED.set(false);
		Deserializer.loadBlackList();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"java.lang.StringBuilder",
			"java.util.HashMap",
			"io.antmedia.AppSettings",
			"org.springframework.context.support.ClassPathXmlApplicationContext"
	})
	void shouldFallbackToMapForDisallowedClassNames(String className) {
		IoBuffer buf = encodeTypedObject(className, Map.of("key", "value"));

		Object result = Deserializer.deserialize(new Input(buf), Object.class);

		assertThat(result).isInstanceOf(ObjectMap.class);
		assertThat(((Map<?, ?>) result).get("key")).isEqualTo("value");
	}

	@Test
	void shouldNeverInvokeConstructorOfDisallowedClass() {
		IoBuffer buf = encodeTypedObject(ProbeGadget.class.getName(), Map.of("name", "test"));

		Object result = Deserializer.deserialize(new Input(buf), Object.class);

		assertThat(ProbeGadget.INSTANTIATED.get()).isFalse();
		assertThat(result).isInstanceOf(ObjectMap.class);
	}

	@Test
	void shouldInstantiateAllowedFlexCompatibilityClassesAndAliases() {
		Map<String, Object> props = new LinkedHashMap<>();
		props.put("operation", "publish");
		props.put("destination", "live");
		props.put("remoteUsername", "alice");
		IoBuffer buf = encodeTypedObject("flex.messaging.messages.RemotingMessage", props);

		Object result = Deserializer.deserialize(new Input(buf), Object.class);

		assertThat(result).isInstanceOf(RemotingMessage.class);
		RemotingMessage message = (RemotingMessage) result;
		assertThat(message.getOperation()).isEqualTo("publish");
		assertThat(message.getDestination()).isEqualTo("live");
		assertThat(message.getRemoteUsername()).isEqualTo("alice");

		Input input = new Input(IoBuffer.allocate(0));
		assertThat(input.newInstance("DSA")).isInstanceOf(AsyncMessageExt.class);
		assertThat(input.newInstance("DSC")).isInstanceOf(CommandMessageExt.class);
		assertThat(input.newInstance("DSK")).isInstanceOf(AcknowledgeMessageExt.class);
	}

	@Test
	void shouldSkipBeanUtilsExpressionPropertiesDuringReadBean() {
		Map<String, Object> props = new LinkedHashMap<>();
		props.put("destination", "live");
		props.put("remoteUsername", "alice");
		props.put("headers(injected)", "evil");
		props.put("headers.nested", "evil");
		props.put("headers[0]", "evil");
		props.put("class.classLoader", "evil");
		IoBuffer buf = encodeTypedObject("flex.messaging.messages.RemotingMessage", props);

		Object result = Deserializer.deserialize(new Input(buf), Object.class);

		assertThat(result).isInstanceOf(RemotingMessage.class);
		RemotingMessage message = (RemotingMessage) result;
		assertThat(message.getDestination()).isEqualTo("live");
		assertThat(message.getRemoteUsername()).isEqualTo("alice");
		assertThat(message.getHeaders()).isEmpty();
	}

	@Test
	void shouldResolveSimplePropertyTypesAndIgnoreExpressionPaths() {
		Input input = new Input(IoBuffer.allocate(0));
		RemotingMessage message = new RemotingMessage();

		assertThat(input.getPropertyType(message, "destination")).isEqualTo(String.class);
		assertThat(input.getPropertyType(message, "remoteUsername")).isEqualTo(String.class);
		// without the guard BeanUtils walks getClass().getClassLoader() and returns ClassLoader.class
		assertThat(input.getPropertyType(message, "class.classLoader")).isEqualTo(Object.class);
		assertThat(input.getPropertyType(message, "headers(injected)")).isEqualTo(Object.class);
		assertThat(input.getPropertyType(message, "headers.nested")).isEqualTo(Object.class);
		assertThat(input.getPropertyType(message, "headers[0]")).isEqualTo(Object.class);
	}

	@Test
	void shouldPreserveLegitimateAmf0ClientPayloads() {
		IoBuffer buf = IoBuffer.allocate(256).setAutoExpand(true);
		Output out = new Output(buf);

		ObjectMap<String, Object> connectParams = new ObjectMap<>();
		connectParams.put("app", "LiveApp");
		connectParams.put("tcUrl", "rtmp://localhost/LiveApp");
		connectParams.put("flashVer", "FMLE/3.0");
		connectParams.put("fpad", false);
		connectParams.put("audioCodecs", 3191.0);

		List<Object> items = List.of("stream1", 42.0, true);

		RemotingMessage outgoing = new RemotingMessage();
		outgoing.setOperation("getStream");
		outgoing.setSource("live");
		outgoing.setDestination("LiveApp");
		outgoing.setRemoteUsername("bob");

		Serializer.serialize(out, connectParams);
		Serializer.serialize(out, items);
		Serializer.serialize(out, outgoing);
		buf.flip();

		Input in = new Input(buf);
		Map<String, Object> decodedConnect = Deserializer.deserialize(in, Object.class);
		List<Object> decodedItems = Deserializer.deserialize(in, Object.class);
		Object decodedMessage = Deserializer.deserialize(in, Object.class);

		assertThat(decodedConnect)
				.containsEntry("app", "LiveApp")
				.containsEntry("tcUrl", "rtmp://localhost/LiveApp")
				.containsEntry("flashVer", "FMLE/3.0")
				.containsEntry("fpad", false)
				.containsEntry("audioCodecs", 3191.0);
		assertThat(decodedItems).containsExactly("stream1", 42.0, true);
		assertThat(decodedMessage).isInstanceOf(RemotingMessage.class);
		RemotingMessage incoming = (RemotingMessage) decodedMessage;
		assertThat(incoming.getOperation()).isEqualTo("getStream");
		assertThat(incoming.getSource()).isEqualTo("live");
		assertThat(incoming.getDestination()).isEqualTo("LiveApp");
		assertThat(incoming.getRemoteUsername()).isEqualTo("bob");
	}

	private static IoBuffer encodeTypedObject(String className, Map<String, Object> properties) {
		IoBuffer buf = IoBuffer.allocate(256).setAutoExpand(true);
		Output out = new Output(buf);
		buf.put(AMF.TYPE_CLASS_OBJECT);
		Output.putString(buf, className);
		for (Map.Entry<String, Object> entry : properties.entrySet()) {
			Output.putString(buf, entry.getKey());
			Serializer.serialize(out, entry.getValue());
		}
		buf.put(AMF.END_OF_OBJECT_SEQUENCE);
		buf.flip();
		return buf;
	}
}
