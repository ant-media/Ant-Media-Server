package io.antmedia.cluster;

import java.io.Serializable;

import com.esotericsoftware.kryo.serializers.FieldSerializer.Optional;

import dev.morphia.annotations.Entity;
import dev.morphia.annotations.Field;
import dev.morphia.annotations.Id;
import dev.morphia.annotations.Index;
import dev.morphia.annotations.Indexes;
import dev.morphia.annotations.NotSaved;

@Entity("clusternode")
@Indexes({ @Index(fields = @Field("id"))})
public class ClusterNode implements Serializable {
	
	private static final long serialVersionUID = 1L;
	public static final String ALIVE = "alive";
	public static final String DEAD = "dead";
	public static final long NODE_UPDATE_PERIOD = 5000;
	private static final String LOAD_KRYO_CONTEXT_KEY = "clusterNodeLoad";
	
	@Id
	private String id;
	private String ip;

	/**
	 * Private IPv4 address detected on an active local interface, for monitoring.
	 * Null when no private address is available (including older registrations).
	 * This does not replace the advertised cluster address in {@code ip}.
	 */
	private String privateIp;
	private long lastUpdateTime;
	private String memory;
	private String cpu;

	private int dbQueryAveargeTimeMs;

	// Heartbeat-reported load: streams ingested on this node, players it serves (WebRTC+HLS+DASH,
	// origin-to-edge links excluded) and average GPU utilization with the GPU model (null: no GPU).
	// Boxed so a node that does not report them reads null, not 0.
	// Kept out of Kryo (Redis cluster store): its field layout has no versioning, so an added field
	// makes entries written by older nodes unreadable. The Redis store carries them in a side map.
	@Optional(LOAD_KRYO_CONTEXT_KEY)
	private Integer streams;
	@Optional(LOAD_KRYO_CONTEXT_KEY)
	private Integer viewers;
	@Optional(LOAD_KRYO_CONTEXT_KEY)
	private Integer gpu;
	@Optional(LOAD_KRYO_CONTEXT_KEY)
	private String gpuModel;

	// Admin-defined note set from the management panel. Stored independently of the heartbeat
	// fields (memory/cpu/lastUpdateTime) so periodic node updates never overwrite it.
	private String note;
	
	/** The node's streamSourceFetchEnabled setting. Null, a row written before the field existed, means on. */
	private Boolean streamSourceFetchEnabled;

	@NotSaved
	private String status;
	
	public ClusterNode() {
	}
	
	public ClusterNode(String ip, String id) {
		super();
		this.ip = ip;
		this.id = id;
		this.lastUpdateTime= System.currentTimeMillis();
	}

	public String getId() {
		return id;
	}

	public void setId(String id) {
		this.id = id;
	}

	public String getIp() {
		return ip;
	}

	public void setIp(String ip) {
		this.ip = ip;
	}

	public String getPrivateIp() {
		return privateIp;
	}

	public void setPrivateIp(String privateIp) {
		this.privateIp = privateIp;
	}

	public String getStatus() {
		if((System.currentTimeMillis() - lastUpdateTime) > (NODE_UPDATE_PERIOD*4)) {
			status = ClusterNode.DEAD;
		}
		else {
			status = ClusterNode.ALIVE;
		}
		return status;
	}
	

	public long getLastUpdateTime() {
		return lastUpdateTime;
	}

	public void setLastUpdateTime(long lastUpdateTime) {
		this.lastUpdateTime = lastUpdateTime;
	}

	public String getMemory() {
		return memory;
	}

	public void setMemory(String memory) {
		this.memory = memory;
	}

	public String getCpu() {
		return cpu;
	}

	public void setCpu(String cpu) {
		this.cpu = cpu;
	}

	/**
	 * @return the dbQueryAveargeTimeMs
	 */
	public int getDbQueryAveargeTimeMs() {
		return dbQueryAveargeTimeMs;
	}

	/**
	 * @param dbQueryAveargeTimeMs the dbQueryAveargeTimeMs to set
	 */
	public void setDbQueryAveargeTimeMs(int dbQueryAveargeTimeMs) {
		this.dbQueryAveargeTimeMs = dbQueryAveargeTimeMs;
	}

	public Integer getStreams() {
		return streams;
	}

	public void setStreams(Integer streams) {
		this.streams = streams;
	}

	public Integer getViewers() {
		return viewers;
	}

	public void setViewers(Integer viewers) {
		this.viewers = viewers;
	}

	public Integer getGpu() {
		return gpu;
	}

	public void setGpu(Integer gpu) {
		this.gpu = gpu;
	}

	public String getGpuModel() {
		return gpuModel;
	}

	public void setGpuModel(String gpuModel) {
		this.gpuModel = gpuModel;
	}

	public String getNote() {
		return note;
	}

	public void setNote(String note) {
		this.note = note;
	}

	public boolean isStreamSourceFetchEnabled() {
		return !Boolean.FALSE.equals(streamSourceFetchEnabled);
	}

	public void setStreamSourceFetchEnabled(Boolean streamSourceFetchEnabled) {
		this.streamSourceFetchEnabled = streamSourceFetchEnabled;
	}
}
