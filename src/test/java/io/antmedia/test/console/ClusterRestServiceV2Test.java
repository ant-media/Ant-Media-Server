package io.antmedia.test.console;


import org.junit.jupiter.api.Tag;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import jakarta.servlet.ServletContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.WebApplicationContext;

import io.antmedia.AppSettings;
import io.antmedia.cluster.ClusterNode;
import io.antmedia.cluster.IClusterNotifier;
import io.antmedia.cluster.IClusterStore;
import io.antmedia.console.rest.ClusterRestServiceV2;
import io.antmedia.rest.BroadcastRestService.SimpleStat;
import io.antmedia.rest.model.Result;

@Tag("fast")
public class ClusterRestServiceV2Test {
	
	
	private ClusterRestServiceV2 restService;
	private IClusterStore clusterStore;

	@BeforeEach
	public void before() 
	{
		restService = Mockito.spy(new ClusterRestServiceV2());
		
		
	}
	
	@Test
	public void testClusterRestServicesNoStore() 
	{
		Mockito.doReturn(null).when(restService).getClusterStore();
		
		SimpleStat nodeCount = restService.getNodeCount();
		assertEquals(-1, nodeCount.number);
		
		
		List<ClusterNode> nodeList = restService.getNodeList(0, 10);
		assertEquals(0, nodeList.size());
		
		
		Result deleteNode = restService.deleteNode("any_id");
		assertFalse(deleteNode.isSuccess());
		
	}
	
	@Test
	public void testClusterRestServices() 
	{
		clusterStore = Mockito.mock(IClusterStore.class);
		Mockito.doReturn(clusterStore).when(restService).getClusterStore();
		
		
		Mockito.when(clusterStore.getNodeCount()).thenReturn(999999l);
		SimpleStat nodeCount = restService.getNodeCount();
		assertEquals(999999l, nodeCount.number);
		
		Mockito.when(clusterStore.getClusterNodes(0, 100)).thenReturn(Arrays.asList(new ClusterNode()));
		List<ClusterNode> nodeList = restService.getNodeList(0, 100);
		assertEquals(1, nodeList.size());
		
		Mockito.when(clusterStore.deleteNode("any_id")).thenReturn(true);
		Result deleteNode = restService.deleteNode("any_id");
		assertTrue(deleteNode.isSuccess());

	}

	@Test
	public void testClusterBeanOnlyInClusterMode()
	{
		ServletContext servletContext = Mockito.mock(ServletContext.class);
		WebApplicationContext context = Mockito.mock(WebApplicationContext.class);
		Mockito.when(servletContext.getAttribute(WebApplicationContext.ROOT_WEB_APPLICATION_CONTEXT_ATTRIBUTE)).thenReturn(context);
		ReflectionTestUtils.setField(restService, "servletContext", servletContext);

		//a standalone server has no cluster bean
		assertNull(restService.getClusterNotifier());
		assertNull(restService.getClusterStore());
		assertNull(restService.getLeader());

		IClusterNotifier clusterNotifier = Mockito.mock(IClusterNotifier.class);
		Mockito.when(context.containsBean(IClusterNotifier.BEAN_NAME)).thenReturn(true);
		Mockito.when(context.getBean(IClusterNotifier.BEAN_NAME)).thenReturn(clusterNotifier);
		ClusterNode leader = new ClusterNode("10.0.0.1", "leader");
		Mockito.when(clusterNotifier.getLeader()).thenReturn(leader);
		assertEquals(leader, restService.getLeader());
	}

	@Test
	public void testClusterNode()
	{
		ClusterNode node = new ClusterNode("192.168.1.1", "node-1");
		assertEquals("192.168.1.1", node.getIp());
		assertEquals("node-1", node.getId());
		assertNull(node.getNote());
		assertNull(node.getStreams());
		assertNull(node.getViewers());
		assertNull(node.getGpu());
		assertNull(node.getGpuModel());

		node.setId("node-2");
		node.setIp("10.0.0.5");
		node.setMemory("2048");
		node.setCpu("50");
		node.setDbQueryAveargeTimeMs(7);
		node.setLastUpdateTime(12345L);
		node.setNote("origin node in eu-west-1");
		node.setStreams(3);
		node.setViewers(42);
		node.setGpu(65);
		node.setGpuModel("2x NVIDIA T4");

		assertEquals("node-2", node.getId());
		assertEquals("10.0.0.5", node.getIp());
		assertEquals("2048", node.getMemory());
		assertEquals("50", node.getCpu());
		assertEquals(7, node.getDbQueryAveargeTimeMs());
		assertEquals(12345L, node.getLastUpdateTime());
		assertEquals("origin node in eu-west-1", node.getNote());
		assertEquals(3, node.getStreams());
		assertEquals(42, node.getViewers());
		assertEquals(65, node.getGpu());
		assertEquals("2x NVIDIA T4", node.getGpuModel());

		// status is derived from how stale the last heartbeat is
		node.setLastUpdateTime(System.currentTimeMillis());
		assertEquals(ClusterNode.ALIVE, node.getStatus());

		node.setLastUpdateTime(System.currentTimeMillis() - ClusterNode.NODE_UPDATE_PERIOD * 5);
		assertEquals(ClusterNode.DEAD, node.getStatus());
	}

	@Test
	public void testUpdateNodeNote()
	{
		// no cluster store -> rejected
		Mockito.doReturn(null).when(restService).getClusterStore();
		assertFalse(restService.updateNodeNote("node-1", "hello").isSuccess());

		clusterStore = Mockito.mock(IClusterStore.class);
		Mockito.doReturn(clusterStore).when(restService).getClusterStore();
		Mockito.when(clusterStore.updateClusterNodeNote(Mockito.anyString(), Mockito.anyString())).thenReturn(true);

		// over the limit -> rejected before the store is touched
		String tooLong = "x".repeat(ClusterRestServiceV2.MAX_NODE_NOTE_LENGTH + 1);
		assertFalse(restService.updateNodeNote("node-1", tooLong).isSuccess());
		Mockito.verify(clusterStore, Mockito.never()).updateClusterNodeNote(Mockito.anyString(), Mockito.anyString());

		// exactly at the limit is allowed
		String maxLen = "x".repeat(ClusterRestServiceV2.MAX_NODE_NOTE_LENGTH);
		assertTrue(restService.updateNodeNote("node-1", maxLen).isSuccess());

		// note is trimmed, and a null note clears it with an empty string
		restService.updateNodeNote("node-1", "  hello  ");
		Mockito.verify(clusterStore).updateClusterNodeNote("node-1", "hello");
		restService.updateNodeNote("node-1", null);
		Mockito.verify(clusterStore).updateClusterNodeNote("node-1", "");
	}

}
