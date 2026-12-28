package org.red5.io.amf3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import org.red5.compatibility.flex.messaging.io.ArrayCollection;
import org.red5.compatibility.flex.messaging.io.ObjectProxy;
import org.red5.compatibility.flex.messaging.messages.AsyncMessage;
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
	void shouldBlockDisallowedClassesInTypedObjects(String className) {
		IoBuffer buf = encodeDynamicObject(className, Map.of("key", "value"));

		Object result = deserializeAmf3(buf);

		assertThat(result).isNull();
	}

	@Test
	void shouldNeverInstantiateDisallowedDynamicOrExternalizableClass() {
		IoBuffer dynamicBuf = encodeDynamicObject(ProbeGadget.class.getName(), Map.of("name", "test"));
		assertThat(deserializeAmf3(dynamicBuf)).isNull();
		assertThat(ProbeGadget.INSTANTIATED.get()).isFalse();

		IoBuffer externalizableBuf = IoBuffer.allocate(128).setAutoExpand(true);
		Output out = new Output(externalizableBuf);
		out.enforceAMF3();
		externalizableBuf.put(AMF3.TYPE_OBJECT);
		out.putInteger(AMF3.TYPE_OBJECT_EXTERNALIZABLE << 2 | 1 << 1 | 1);
		out.putString(ProbeGadget.class.getName());
		externalizableBuf.flip();

		assertThatThrownBy(() -> deserializeAmf3(externalizableBuf))
				.isInstanceOf(RuntimeException.class)
				.hasMessageContaining("Could not instantiate class");
		assertThat(ProbeGadget.INSTANTIATED.get()).isFalse();
	}

	@Test
	void shouldSkipBeanUtilsExpressionPropertiesInAmf3Object() {
		Map<String, Object> props = new LinkedHashMap<>();
		props.put("operation", "play");
		props.put("remoteUsername", "bob");
		props.put("headers(injected)", "evil");
		props.put("headers.nested", "evil");
		props.put("headers[0]", "evil");
		props.put("class.classLoader", "evil");
		IoBuffer buf = encodeDynamicObject("flex.messaging.messages.RemotingMessage", props);

		Object result = deserializeAmf3(buf);

		assertThat(result).isInstanceOf(RemotingMessage.class);
		RemotingMessage message = (RemotingMessage) result;
		assertThat(message.getOperation()).isEqualTo("play");
		assertThat(message.getRemoteUsername()).isEqualTo("bob");
		assertThat(message.getHeaders()).isEmpty();
	}

	@Test
	void shouldSkipExpressionPropertiesAndKeepSimplePropertiesInPendingObject() {
		IoBuffer buf = IoBuffer.allocate(256).setAutoExpand(true);
		Output out = new Output(buf);
		out.enforceAMF3();

		// outer AsyncMessage (ref 0) -> body -> inner AsyncMessageExt (ref 1) -> circular refs back to ref 0
		buf.put(AMF3.TYPE_OBJECT);
		out.putInteger(AMF3.TYPE_OBJECT_VALUE << 2 | 1 << 1 | 1);
		out.putString(AsyncMessage.class.getName());
		out.putString("body");

		buf.put(AMF3.TYPE_OBJECT);
		out.putInteger(AMF3.TYPE_OBJECT_VALUE << 2 | 1 << 1 | 1);
		out.putString(AsyncMessageExt.class.getName());

		out.putString("message");
		buf.put(AMF3.TYPE_OBJECT);
		out.putInteger(0);

		out.putString("headers(cycle)");
		buf.put(AMF3.TYPE_OBJECT);
		out.putInteger(0);

		out.putString("headers.nested");
		buf.put(AMF3.TYPE_OBJECT);
		out.putInteger(0);

		out.putString("");
		out.putString("");
		buf.flip();

		Object result = deserializeAmf3(buf);

		assertThat(result).isInstanceOf(AsyncMessage.class);
		AsyncMessage outer = (AsyncMessage) result;
		assertThat(outer.getBody()).isInstanceOf(AsyncMessageExt.class);
		AsyncMessageExt inner = (AsyncMessageExt) outer.getBody();
		assertThat(inner.getMessage()).isSameAs(outer);
		assertThat(inner.getHeaders()).isEmpty();
	}

	@Test
	void shouldPreserveLegitimateAmf3ClientPayloads() {
		IoBuffer buf = IoBuffer.allocate(512).setAutoExpand(true);
		Output out = new Output(buf);
		out.enforceAMF3();

		ObjectMap<String, Object> anonymous = new ObjectMap<>();
		anonymous.put("app", "LiveApp");
		anonymous.put("count", 3);
		anonymous.put("live", true);

		List<Object> list = List.of("a", 7, false);

		RemotingMessage outgoing = new RemotingMessage();
		outgoing.setOperation("subscribe");
		outgoing.setSource("live");
		outgoing.setDestination("LiveApp");
		outgoing.setRemoteUsername("alice");

		ObjectProxy<String, Object> proxy = new ObjectProxy<>(Map.of("stream", "cam1"));
		ArrayCollection<String> collection = new ArrayCollection<>(new String[] {"one", "two"});

		Serializer.serialize(out, anonymous);
		Serializer.serialize(out, list);
		out.writeObject(outgoing);
		out.writeObject(proxy);
		out.writeObject(collection);
		buf.flip();

		Input in = new Input(buf);
		in.enforceAMF3();

		Map<String, Object> decodedAnonymous = Deserializer.deserialize(in, Object.class);
		List<Object> decodedList = Deserializer.deserialize(in, Object.class);
		Object decodedRemoting = Deserializer.deserialize(in, Object.class);
		Object decodedProxy = Deserializer.deserialize(in, Object.class);
		Object decodedCollection = Deserializer.deserialize(in, Object.class);

		assertThat(decodedAnonymous)
				.containsEntry("app", "LiveApp")
				.containsEntry("count", 3)
				.containsEntry("live", true);
		assertThat(decodedList).containsExactly("a", 7, false);

		assertThat(decodedRemoting).isInstanceOf(RemotingMessage.class);
		RemotingMessage incoming = (RemotingMessage) decodedRemoting;
		assertThat(incoming.getOperation()).isEqualTo("subscribe");
		assertThat(incoming.getSource()).isEqualTo("live");
		assertThat(incoming.getDestination()).isEqualTo("LiveApp");
		assertThat(incoming.getRemoteUsername()).isEqualTo("alice");

		assertThat(decodedProxy).isInstanceOf(ObjectProxy.class);
		assertThat(((ObjectProxy<?, ?>) decodedProxy).get("stream")).isEqualTo("cam1");

		assertThat(decodedCollection).isInstanceOf(ArrayCollection.class);
		assertThat(((ArrayCollection<?>) decodedCollection).toArray(new Object[0])).containsExactly("one", "two");
	}

	@Test
	void shouldDeserializeFlexExternalizableAliasMessages() {
		IoBuffer buf = IoBuffer.allocate(128).setAutoExpand(true);
		Output out = new Output(buf);
		out.enforceAMF3();

		buf.put(AMF3.TYPE_OBJECT);
		out.putInteger(AMF3.TYPE_OBJECT_EXTERNALIZABLE << 2 | 1 << 1 | 1);
		out.putString("DSC");
		buf.put((byte) 0x04);
		out.writeString("live");
		buf.put((byte) 0x00);
		buf.put((byte) 0x01);
		out.writeNumber(5);
		buf.flip();

		Object result = deserializeAmf3(buf);

		assertThat(result).isInstanceOf(CommandMessageExt.class);
		CommandMessageExt message = (CommandMessageExt) result;
		assertThat(message.getDestination()).isEqualTo("live");
		assertThat(message.getOperation()).isEqualTo(5);
	}

	private static Object deserializeAmf3(IoBuffer buf) {
		Input in = new Input(buf);
		in.enforceAMF3();
		return Deserializer.deserialize(in, Object.class);
	}

	private static IoBuffer encodeDynamicObject(String className, Map<String, Object> properties) {
		IoBuffer buf = IoBuffer.allocate(256).setAutoExpand(true);
		Output out = new Output(buf);
		out.enforceAMF3();
		buf.put(AMF3.TYPE_OBJECT);
		out.putInteger(AMF3.TYPE_OBJECT_VALUE << 2 | 1 << 1 | 1);
		out.putString(className);
		for (Map.Entry<String, Object> entry : properties.entrySet()) {
			out.putString(entry.getKey());
			Serializer.serialize(out, entry.getValue());
		}
		out.putString("");
		buf.flip();
		return buf;
	}
}
