package io.antmedia.statistic;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.Properties;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.ToLongFunction;
import java.util.concurrent.ExecutionException;
import java.util.stream.IntStream;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.http.HttpHeaders;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.client.methods.HttpRequestBase;
import org.apache.http.client.methods.RequestBuilder;
import org.apache.http.entity.ContentType;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.impl.client.LaxRedirectStrategy;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.LongSerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.bytedeco.javacpp.Pointer;
import org.red5.server.Launcher;
import org.red5.server.api.IServer;
import org.red5.server.api.listeners.IScopeListener;
import org.red5.server.api.scope.IScope;
import org.red5.server.api.scope.ScopeType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import io.antmedia.AntMediaApplicationAdapter;
import io.antmedia.FFmpegUtilities;
import io.antmedia.SystemUtils;
import io.antmedia.analytic.model.PublishStatsEvent;
import io.antmedia.console.AdminApplication;
import io.antmedia.console.datastore.AbstractConsoleDataStore;
import io.antmedia.console.rest.CommonRestService;
import io.antmedia.datastore.db.DataStore;
import io.antmedia.datastore.db.types.Licence;
import io.antmedia.datastore.db.types.User;
import io.antmedia.licence.ILicenceService;
import io.antmedia.muxer.IAntMediaStreamHandler;
import io.antmedia.rest.RestServiceBase;
import io.antmedia.rest.WebRTCClientStats;
import io.antmedia.rest.model.Version;
import io.antmedia.datastore.db.types.UserType;
import io.antmedia.settings.ServerSettings;
import io.antmedia.statistic.GPUUtils.MemoryStatus;
import io.antmedia.statistic.type.StreamMetricsHistory;
import io.antmedia.webrtc.api.IWebRTCAdaptor;
import io.antmedia.websocket.WebSocketCommunityHandler;
import io.vertx.core.Vertx;
import io.vertx.ext.dropwizard.MetricsService;


public class StatsCollector implements IStatsCollector, ApplicationContextAware, DisposableBean {	

	public static final String FREE_NATIVE_MEMORY = "freeNativeMemory";

	public static final String TOTAL_NATIVE_MEMORY = "totalNativeMemory";

	public static final String IN_USE_NATIVE_MEMORY = "inUseNativeMemory";

	public static final String AVAILABLE_MEMORY = "availableMemory";

	public static final String IN_USE_SWAP_SPACE = "inUseSwapSpace";

	public static final String FREE_SWAP_SPACE = "freeSwapSpace";

	public static final String TOTAL_SWAP_SPACE = "totalSwapSpace";

	public static final String VIRTUAL_MEMORY = "virtualMemory";

	public static final String PROCESSOR_COUNT = "processorCount";

	public static final String JAVA_VERSION = "javaVersion";

	public static final String OS_ARCH = "osArch";

	public static final String OS_NAME = "osName";

	public static final String IN_USE_SPACE = "inUseSpace";

	public static final String FREE_SPACE = "freeSpace";

	public static final String TOTAL_SPACE = "totalSpace";

	public static final String USABLE_SPACE = "usableSpace";

	public static final String IN_USE_MEMORY = "inUseMemory";

	public static final String FREE_MEMORY = "freeMemory";

	public static final String TOTAL_MEMORY = "totalMemory";

	public static final String MAX_MEMORY = "maxMemory";

	public static final String PROCESS_CPU_LOAD = "processCPULoad";
	
	public static final String SYSTEM_LOAD_AVERAGE_IN_LAST_MINUTE = "systemLoadAverageLastMinute";

	public static final String SYSTEM_CPU_LOAD = "systemCPULoad";

	public static final String PROCESS_CPU_TIME = "processCPUTime";

	public static final String CPU_USAGE = "cpuUsage";

	public static final String INSTANCE_ID = "instanceId";

	public static final String MARKETPLACE_NAME = "marketplace";

	public static final String USER_EMAIL = "userEmail";

	public static final String LICENSE_VALID = "licenseValid";

	public static final String INSTANCE_TYPE = "instanceType";

	public static final String INSTANCE_VERSION = "instanceVersion";
	
	public static final String INSTANCE_BUILD_NUMBER = "instanceBuildNumber";

	public static final String JVM_MEMORY_USAGE = "jvmMemoryUsage";

	public static final String NATIVE_MEMORY_USAGE = "nativeMemoryUsage";

	public static final String SYSTEM_INFO = "systemInfo";

	public static final String SYSTEM_MEMORY_INFO = "systemMemoryInfo";

	public static final String FILE_SYSTEM_INFO = "fileSystemInfo";

	public static final String GPU_UTILIZATION = "gpuUtilization";
	
	public static final String GPU_ENCODER_UTILIZATION = "gpuEncoderUtilization";
	
	public static final String GPU_DECODER_UTILIZATION = "gpuDecoderUtilization";

	public static final String GPU_DEVICE_INDEX = "index";

	public static final String GPU_MEMORY_UTILIZATION = "memoryUtilization";

	public static final String GPU_MEMORY_TOTAL = "memoryTotal";

	public static final String GPU_MEMORY_FREE = "memoryFree";

	public static final String GPU_MEMORY_USED = "memoryUsed";

	public static final String GPU_DEVICE_NAME = "deviceName";

	public static final String GPU_USAGE_INFO = "gpuUsageInfo";

	public static final String FFMPEG_BUILD_INFO = "ffmpegBuildInfo";

	public static final String TOTAL_LIVE_STREAMS = "totalLiveStreamSize";

	public static final String LOCAL_WEBRTC_LIVE_STREAMS = "localWebRTCLiveStreams";
	
	public static final String DB_AVERAGE_QUERY_TIME_MS = "dbAverageQueryTimeMs";

	public static final String LOCAL_LIVE_STREAMS = "localLiveStreams";

	public static final String LOCAL_WEBRTC_VIEWERS = "localWebRTCViewers";

	public static final String LOCAL_HLS_VIEWERS = "localHLSViewers";

	public static final String LOCAL_DASH_VIEWERS = "localDASHViewers";

	private static final String TIME = "time";

	protected static final Logger logger = LoggerFactory.getLogger(StatsCollector.class);

	private static final String MEASURED_BITRATE = "measured_bitrate";

	private static final String SEND_BITRATE = "send_bitrate";

	private static final String AUDIO_FRAME_SEND_PERIOD = "audio_frame_send_period";

	private static final String VIDEO_FRAME_SEND_PERIOD = "video_frame_send_period";

	private static final String STREAM_ID = "streamId";

	private static final String WEBRTC_CLIENT_ID = "webrtcClientId";

	private static final String WEBRTC_VIEWER_INFO = "webrtcViewerInfo";

	private Queue<IScope> scopes = new ConcurrentLinkedQueue<>();

	public static final String GA_TRACKING_ID = "UA-93263926-3";

	private Vertx vertx;
	private Queue<Integer> cpuMeasurements = new ConcurrentLinkedQueue<>();
	private Queue<Integer> processCpuMeasurements = new ConcurrentLinkedQueue<>();

	private static Gson gson = new Gson();

	private int windowSize = 5;
	private int measurementPeriod = 1000;
	private int staticSendPeriod = 15000;

	private int historySamplePeriod = 5000;
	private int historySize = 60;
	private long historyTimerId = -1;
	private final Queue<ResourceSample> resourceHistory = new ConcurrentLinkedQueue<>();

	// Per-app metric history (viewers, live streams), keyed by app name. Values are read from each
	// app's data store, so they are cluster-wide when writeStatsToDatastore is on (the default).
	// In-memory only - lost on restart and built up again from empty; a separate timer from the
	// resource history above so the heavier per-app reads run at their own (slower) cadence.
	private int appMetricsSamplePeriod = 15000;
	private int appMetricsHistorySize = 2880;
	private long appMetricsTimerId = -1;
	private final Map<String, Queue<AppSample>> appMetricsHistory = new ConcurrentHashMap<>();
	// Live streams of all apps from the last app sample, cluster-wide like the counts it sums, so the
	// resource history's live series matches applications-info. -1 while the app sampler is off or
	// has not run yet: the resource history falls back to this node's streams then.
	private volatile int allAppsLiveStreams = -1;

	// Per-stream metric history, keyed app -> streamId. Push-fed from setQualityParameters on each
	// quality update (~STAT_UPDATE_PERIOD_MS), so no timer here; in-memory only (lost on restart).
	// Memory scales with concurrent live streams * size: ~24 MB for 500 streams at the 720 (2h) default.
	private int streamMetricsHistorySize = 720;
	private final Map<String, Map<String, StreamHistory>> streamMetricsHistory = new ConcurrentHashMap<>();

	// Network throughput, derived from cumulative NIC byte counters between samples.
	private long prevNetRxBytes = -1;
	private long prevNetTxBytes = -1;
	private long prevNetSampleNanos = 0;
	private volatile double netInMbps = 0;
	private volatile double netOutMbps = 0;
	private volatile long netUplinkMbps = 0;

	private static int cpuLoad;
	private static int processCpuLoad;
	private int cpuLimit = 75;
	
	
	/**
	 * Memory limit in percentage
	 */
	private int memoryLimit = 75;

	/**
	 * Min Free Ram Size that free memory should be always more than min
	 * Use {@link #memoryLimit}
	 */
	private int minFreeRamSize = 50;

	private String kafkaBrokers = null;

	public static final String INSTANCE_STATS_TOPIC_NAME = "ams-instance-stats";

	public static final String WEBRTC_STATS_TOPIC_NAME = "ams-webrtc-stats";

	public static final String UP_TIME = "up-time";

	public static final String START_TIME = "start-time";

	public static final String SERVER_TIMING = "server-timing";

	public static final String METRIC_HISTORY_CPU = "cpu";
	public static final String METRIC_HISTORY_MEMORY = "mem";
	public static final String METRIC_HISTORY_DISK = "disk";
	public static final String METRIC_HISTORY_HEAP = "heap";
	public static final String METRIC_HISTORY_DB_QUERY = "db";
	public static final String METRIC_HISTORY_LIVE_STREAMS = "live";
	public static final String METRIC_HISTORY_NET_OUT = "netOut";
	public static final String METRIC_HISTORY_NET_IN = "netIn";

	public static final String METRIC_HISTORY_VIEWERS = "viewers";
	public static final String METRIC_HISTORY_STREAMS = "streams";

	// Physical NICs only: a real device exposes /sys/class/net/<if>/device; virtual ones
	// (lo, veth, docker0, br-*, bond*, vlan, tun/tap) do not. All reads here are unprivileged.
	private static final File NET_DIR = new File("/sys/class/net");

	private static final String ENCODERS_BLOCKED = "encoders-blocked";

	private static final String ENCODERS_NOT_OPENED = "encoders-not-opened";

	private static final String PUBLISH_TIMEOUT_ERRORS = "publish-timeout-errors";

	private static final String THREAD_DUMP = "thread-dump";

	public static final String DEAD_LOCKED_THREAD = "dead-locked-thread";

	public static final String THREAD_COUNT = "thread-count";

	public static final String THREAD_PEEK_COUNT = "thread-peek-count";

	private static final String THREAD_NAME = "thread-name";

	private static final String THREAD_ID = "thread-id";

	private static final String THREAD_BLOCKED_TIME = "blocked-time";

	private static final String THREAD_BLOCKED_COUNT = "blocked-count";

	private static final String THREAD_WAITED_TIME = "waited-time";

	private static final String THREAD_WAITED_COUNT = "waited-count";

	private static final String THREAD_LOCK_NAME = "lock-name";

	private static final String THREAD_LOCK_OWNER_ID = "lock-owner-id";

	private static final String THREAD_LOCK_OWNER_NAME = "lock-owner-name";

	private static final String THREAD_IN_NATIVE = "in-native";

	private static final String THREAD_SUSPENDED = "suspended";

	private static final String THREAD_STATE = "state";

	private static final String THREAD_CPU_TIME = "cpu-time";

	private static final String THREAD_USER_TIME = "user-time";

	public static final String IN_USE_JVM_NATIVE_MEMORY = "inUseMemory";

	public static final String MAX_JVM_NATIVE_MEMORY = "maxMemory";

	public static final String JVM_NATIVE_MEMORY_USAGE = "jvmNativeMemoryUsage";

	private static final String HOST_ADDRESS = "host-address";

	private static final String IP_ADDRESS = "ip-address";

	private static final String VERTX_WORKER_QUEUE_SIZE = "vertx.pools.worker.vert.x-worker-thread.queue-size";

	private static final String VERTX_WORKER_THREAD_QUEUE_SIZE = "vertx-worker-thread-queue-size";

	private static final String WEBRTC_VERTX_WORKER_THREAD_QUEUE_SIZE = "webrtc-vertx-worker-thread-queue-size";


	public static final String HOOK_HIGH_RESOURCE_USAGE = "highResourceUsage";
	public static final String HOOK_UNEXPECTED_SERVER_SHUTDOWN = "unexpectedServerShutdown";

	private static final String SOFTWARE_VERSION = "softwareVersion";


	private Producer<Long,String> kafkaProducer = null;

	private long cpuMeasurementTimerId = -1;

	private long kafkaTimerId = -1;

	private boolean heartBeatEnabled = true;

	private long hearbeatPeriodicTask;

	private int heartbeatPeriodMs = 300000;

	private String hostAddress;

	private Vertx webRTCVertx;

	private int time2Log = 0;

	private String marketplace;

	private static MetricsService vertXMetrics;

	private static MetricsService webRTCVertxMetrics;

	private ILicenceService licenseService;

	private String userEmail;

	/**
	 * Webhook url to notify high resource usage, unexpected shutdown. More callbacks can be added
	 */
	private String webhookURL;

	private long unexpectedShutDownDelayMs = 30000;

	private Version version;


	public void start() {
		cpuMeasurementTimerId  = getVertx().setPeriodic(measurementPeriod, l -> 
		{
			addCpuMeasurement(SystemUtils.getSystemCpuLoad(), SystemUtils.getProcessCpuLoad());

			
			//log every 5 minute
			if (300000/measurementPeriod == time2Log) {
				if(logger != null) 
				{

					int vertxWorkerQueueSize = getVertWorkerQueueSizeStatic();

					int webRTCVertxWorkerQueueSize = getWebRTCVertxWorkerQueueSizeStatic();

					logger.info("System CPU:%{} Process CPU:%{} System Load Average:{} Memory:%{} Vertx worker queue size:{} WebRTCVertx worker queue size:{}", 
							cpuLoad, SystemUtils.getProcessCpuLoad(), SystemUtils.getSystemLoadAverageLastMinute(), getMemoryLoad(),
							vertxWorkerQueueSize, webRTCVertxWorkerQueueSize);
					
					for (Iterator<IScope> iterator = scopes.iterator(); iterator.hasNext();) { 
						
						IScope scope = iterator.next();
						AntMediaApplicationAdapter adaptor = null;

						if ((adaptor = getAppAdaptor(scope.getContext().getApplicationContext())) != null)
						{
							logger.info("DB Average Query Time:{}ms and Query Count:{} for app:{}", adaptor.getDataStore().getAverageQueryTimeMs(), adaptor.getDataStore().getExecutedQueryCount(), scope.getName());
						
						}
					}
					
					
				}

				time2Log = 0;
			}
			time2Log++;
		});
		startKafkaProducer();

		startResourceHistory();

		startAppMetricsHistory();

		if (heartBeatEnabled) {

			logger.warn("Starting heartbeats for the version:{} and type:{}", getVersion().getVersionName() , getVersion().getVersionType());

			getVertx().setPeriodic(heartbeatPeriodMs, l -> startAnalytic());
		}
		else {
			logger.info("Heartbeats are disabled for this instance");
		}


		//Notify for unexpected shutdowns
		if (webhookURL != null && !webhookURL.isEmpty())  {
			//let is pass some time to make all scopes are ready
			getVertx().setTimer(unexpectedShutDownDelayMs , h -> {

				ArrayList<String> appNames = new ArrayList<>();
				for (Iterator<IScope> iterator = scopes.iterator(); iterator.hasNext();) { 
					IScope scope = iterator.next();

					AntMediaApplicationAdapter adaptor = null;

					if ((adaptor = getAppAdaptor(scope.getContext().getApplicationContext())) != null 
							&& !adaptor.isShutdownProperly())
					{
						appNames.add(scope.getName());
					}
				}

				if (!appNames.isEmpty()) 
				{
					sendUnexpectedShutdownHook(appNames);
				}

			});
		}
	}

	private void startKafkaProducer() {
		if (kafkaBrokers != null && !kafkaBrokers.isEmpty()) {
			kafkaProducer = createKafkaProducer();		

			kafkaTimerId  = getVertx().setPeriodic(staticSendPeriod, l -> {
				sendInstanceStats(scopes);
				sendWebRTCClientStats();
			});
		}	
	}

	private static int getVertWorkerQueueSizeStatic() {
		io.vertx.core.json.JsonObject queueSizeMetrics = vertXMetrics.getMetricsSnapshot(VERTX_WORKER_QUEUE_SIZE);
		io.vertx.core.json.JsonObject jsonObject = null;
		if (queueSizeMetrics != null) {
			jsonObject = queueSizeMetrics.getJsonObject(VERTX_WORKER_QUEUE_SIZE);
		}
		return jsonObject != null ? jsonObject.getInteger("count") : -1;
	}

	public int getVertWorkerQueueSize() {
		return getVertWorkerQueueSizeStatic();
	}

	private static int getWebRTCVertxWorkerQueueSizeStatic() {
		io.vertx.core.json.JsonObject queueSizeMetrics = webRTCVertxMetrics.getMetricsSnapshot(VERTX_WORKER_QUEUE_SIZE);
		io.vertx.core.json.JsonObject jsonObject = null;
		if (queueSizeMetrics != null) {
			jsonObject = queueSizeMetrics.getJsonObject(VERTX_WORKER_QUEUE_SIZE);
		}
		return jsonObject != null ? jsonObject.getInteger("count") : -1;
	}

	public int getWebRTCVertxWorkerQueueSize() {
		return getWebRTCVertxWorkerQueueSizeStatic();
	}

	private void sendWebRTCClientStats() {
		getVertx().executeBlocking(
				() -> {
					collectAndSendWebRTCClientsStats();
					return null;
				}, 
				false);
	}


	public void collectAndSendWebRTCClientsStats() {

		for (Iterator<IScope> iterator = scopes.iterator(); iterator.hasNext();) { 
			IScope scope = iterator.next();

			if( scope.getContext().getApplicationContext().containsBean(IWebRTCAdaptor.BEAN_NAME))
			{
				IWebRTCAdaptor webrtcAdaptor = (IWebRTCAdaptor)scope.getContext().getApplicationContext().getBean(IWebRTCAdaptor.BEAN_NAME);
				Set<String> streams = webrtcAdaptor.getStreams();
				List<WebRTCClientStats> webRTCClientStats;
				for (String streamId : streams) {
					webRTCClientStats = webrtcAdaptor.getWebRTCClientStats(streamId);
					sendWebRTCClientStats2Kafka(webRTCClientStats, streamId);			
				}							
			}
		}


	}

	public void sendWebRTCClientStats2Kafka(List<WebRTCClientStats> webRTCClientStatList, String streamId) {
		JsonObject jsonObject;
		String dateTime = DateTimeFormatter.ISO_INSTANT.format(Instant.now());
		for (WebRTCClientStats webRTCClientStat : webRTCClientStatList) 
		{
			jsonObject = new JsonObject();
			jsonObject.addProperty(STREAM_ID, streamId);
			jsonObject.addProperty(WEBRTC_CLIENT_ID, webRTCClientStat.getClientId());
			jsonObject.addProperty(AUDIO_FRAME_SEND_PERIOD, (int)webRTCClientStat.getAudioFrameSendPeriod());
			jsonObject.addProperty(VIDEO_FRAME_SEND_PERIOD, (int)webRTCClientStat.getVideoFrameSendPeriod());
			jsonObject.addProperty(MEASURED_BITRATE, webRTCClientStat.getMeasuredBitrate());
			jsonObject.addProperty(SEND_BITRATE, webRTCClientStat.getSendBitrate());
			jsonObject.addProperty(TIME, dateTime);
			jsonObject.addProperty(HOST_ADDRESS, hostAddress);
			jsonObject.addProperty(WEBRTC_VIEWER_INFO, webRTCClientStat.getClientInfo());
			jsonObject.addProperty(IP_ADDRESS, webRTCClientStat.getClientIp());

			//logstash cannot parse json array so that we send each info separately
			send2Kafka(jsonObject, WEBRTC_STATS_TOPIC_NAME);
		}
	}

	public Producer<Long, String> createKafkaProducer() {
		Properties props = new Properties();
		props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaBrokers);
		props.put(ProducerConfig.CLIENT_ID_CONFIG, Launcher.getInstanceId());
		props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, LongSerializer.class.getName());
		props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
		props.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, 10000);
		return new KafkaProducer<>(props);
	}

	public static JsonObject getFileSystemInfoJSObject() {
		JsonObject jsonObject = new JsonObject();
		jsonObject.addProperty(USABLE_SPACE, SystemUtils.osHDUsableSpace(null));
		jsonObject.addProperty(TOTAL_SPACE, SystemUtils.osHDTotalSpace(null));
		jsonObject.addProperty(FREE_SPACE, SystemUtils.osHDFreeSpace(null));
		jsonObject.addProperty(IN_USE_SPACE, SystemUtils.osHDInUseSpace(null));
		return jsonObject;
	}


	public static JsonObject getGPUInfoJSObject(int deviceIndex, GPUUtils gpuUtils) {
		JsonObject jsonObject = new JsonObject();
		jsonObject.addProperty(GPU_DEVICE_INDEX, deviceIndex);
		jsonObject.addProperty(GPU_UTILIZATION, gpuUtils.getGPUUtilization(deviceIndex));
		jsonObject.addProperty(GPU_MEMORY_UTILIZATION, gpuUtils.getMemoryUtilization(deviceIndex));
		jsonObject.addProperty(GPU_ENCODER_UTILIZATION, gpuUtils.getEncoderUtilization(deviceIndex));
		jsonObject.addProperty(GPU_DECODER_UTILIZATION, gpuUtils.getDecoderUtilization(deviceIndex));

		MemoryStatus memoryStatus = gpuUtils.getMemoryStatus(deviceIndex);
		jsonObject.addProperty(GPU_DEVICE_NAME, GPUUtils.getInstance().getDeviceName(deviceIndex));
		if(memoryStatus != null) {
			jsonObject.addProperty(GPU_MEMORY_TOTAL, memoryStatus.getMemoryTotal());
			jsonObject.addProperty(GPU_MEMORY_FREE, memoryStatus.getMemoryFree());
			jsonObject.addProperty(GPU_MEMORY_USED, memoryStatus.getMemoryUsed());
		}

		return jsonObject;
	}


	public static JsonArray getGPUInfoJSObject() {
		int deviceCount = GPUUtils.getInstance().getDeviceCount();
		JsonArray jsonArray = new JsonArray();
		if (deviceCount > 0) {
			for (int i=0; i < deviceCount; i++) {
				jsonArray.add(getGPUInfoJSObject(i, GPUUtils.getInstance()));
			}
		}
		return jsonArray;
	}

	public static JsonObject getCPUInfoJSObject() {
		JsonObject jsonObject = new JsonObject();
		jsonObject.addProperty(PROCESS_CPU_TIME, SystemUtils.getProcessCpuTime());
		jsonObject.addProperty(SYSTEM_CPU_LOAD,  cpuLoad);
		jsonObject.addProperty(PROCESS_CPU_LOAD, processCpuLoad);
		jsonObject.addProperty(SYSTEM_LOAD_AVERAGE_IN_LAST_MINUTE, SystemUtils.getSystemLoadAverageLastMinute());
		return jsonObject;
	}

	public static ThreadInfo[] getThreadDump() {
		ThreadMXBean threadMXBean = ManagementFactory.getThreadMXBean();
		return threadMXBean.dumpAllThreads(true, true);
	}

	public static JsonArray getThreadDumpJSON() {
		ThreadMXBean threadMXBean = ManagementFactory.getThreadMXBean();

		ThreadInfo[] threadDump = threadMXBean.dumpAllThreads(true, true);
		JsonArray jsonArray = new JsonArray();

		for (int i = 0; i < threadDump.length; i++) {
			JsonObject jsonObject = new JsonObject();

			jsonObject.addProperty(THREAD_NAME, threadDump[i].getThreadName());
			jsonObject.addProperty(THREAD_ID, threadDump[i].getThreadId());
			jsonObject.addProperty(THREAD_BLOCKED_TIME, threadDump[i].getBlockedTime());
			jsonObject.addProperty(THREAD_BLOCKED_COUNT, threadDump[i].getBlockedCount());
			jsonObject.addProperty(THREAD_WAITED_TIME, threadDump[i].getWaitedTime());
			jsonObject.addProperty(THREAD_WAITED_COUNT, threadDump[i].getWaitedCount());
			jsonObject.addProperty(THREAD_LOCK_NAME, threadDump[i].getLockName());
			jsonObject.addProperty(THREAD_LOCK_OWNER_ID, threadDump[i].getLockOwnerId());
			jsonObject.addProperty(THREAD_LOCK_OWNER_NAME, threadDump[i].getLockOwnerName());
			jsonObject.addProperty(THREAD_IN_NATIVE, threadDump[i].isInNative());
			jsonObject.addProperty(THREAD_SUSPENDED, threadDump[i].isSuspended());
			jsonObject.addProperty(THREAD_STATE, threadDump[i].getThreadState().toString());
			jsonObject.addProperty(THREAD_CPU_TIME, threadMXBean.getThreadCpuTime(threadDump[i].getThreadId()));
			jsonObject.addProperty(THREAD_USER_TIME, threadMXBean.getThreadUserTime(threadDump[i].getThreadId()));

			jsonArray.add(jsonObject);
		}

		return jsonArray;

	}

	private static JsonArray getDeadLockedThreads(long[] deadLockedThreads) {
		JsonArray jsonArray = new JsonArray();
		if (deadLockedThreads != null) {
			for (int i = 0; i < deadLockedThreads.length; i++) {
				jsonArray.add(deadLockedThreads[i]);
			}
		}
		return jsonArray;
	}

	public static JsonObject getThreadInfoJSONObject() {
		JsonObject jsonObject = new JsonObject();
		ThreadMXBean threadMXBean = ManagementFactory.getThreadMXBean();
		jsonObject.add(DEAD_LOCKED_THREAD, getDeadLockedThreads(threadMXBean.findDeadlockedThreads()));
		jsonObject.addProperty(THREAD_COUNT, threadMXBean.getThreadCount());
		jsonObject.addProperty(THREAD_PEEK_COUNT, threadMXBean.getPeakThreadCount());

		return jsonObject;
	}

	public static JsonObject getJVMMemoryInfoJSObject() {
		JsonObject jsonObject = new JsonObject();

		jsonObject.addProperty(MAX_MEMORY, SystemUtils.jvmMaxMemory());
		jsonObject.addProperty(TOTAL_MEMORY, SystemUtils.jvmTotalMemory());
		jsonObject.addProperty(FREE_MEMORY, SystemUtils.jvmFreeMemory());
		jsonObject.addProperty(IN_USE_MEMORY, SystemUtils.jvmInUseMemory());
		return jsonObject;
	}

	public static JsonObject getSystemInfoJSObject() {
		JsonObject jsonObject = new JsonObject();
		jsonObject.addProperty(OS_NAME, SystemUtils.osName);
		jsonObject.addProperty(OS_ARCH, SystemUtils.osArch);
		jsonObject.addProperty(JAVA_VERSION, SystemUtils.jvmVersion);
		jsonObject.addProperty(PROCESSOR_COUNT, SystemUtils.osProcessorX);
		return jsonObject;
	}

	public static JsonObject getSysteMemoryInfoJSObject() {
		JsonObject jsonObject = new JsonObject();

		jsonObject.addProperty(VIRTUAL_MEMORY, SystemUtils.osCommittedVirtualMemory());
		jsonObject.addProperty(TOTAL_MEMORY, SystemUtils.osTotalPhysicalMemory());
		jsonObject.addProperty(FREE_MEMORY, SystemUtils.osFreePhysicalMemory());
		jsonObject.addProperty(IN_USE_MEMORY, SystemUtils.osInUsePhysicalMemory());

		//to handle the problem in raspberry pi4 + ubuntu 20.04
		try {
			jsonObject.addProperty(TOTAL_SWAP_SPACE, SystemUtils.osTotalSwapSpace());
			jsonObject.addProperty(FREE_SWAP_SPACE, SystemUtils.osFreeSwapSpace());
			jsonObject.addProperty(IN_USE_SWAP_SPACE, SystemUtils.osInUseSwapSpace());
		}catch (Exception e) {
			logger.error("swap memory statistic can not be read");
		}

		jsonObject.addProperty(AVAILABLE_MEMORY, SystemUtils.osAvailableMemory());

		return jsonObject;
	}

	public static JsonObject getJVMNativeMemoryInfoJSObject() {
		JsonObject jsonObject = new JsonObject();

		long maxPhysicalBytes = Pointer.maxPhysicalBytes();
		long inUsephysicalBytes = Pointer.physicalBytes();

		jsonObject.addProperty(IN_USE_JVM_NATIVE_MEMORY, inUsephysicalBytes);
		jsonObject.addProperty(MAX_JVM_NATIVE_MEMORY, maxPhysicalBytes);
		return jsonObject;
	}


	/**
	 * Returns server uptime and startime in milliseconds
	 * @return
	 */
	public static JsonObject getServerTime() 
	{
		JsonObject jsonObject = new JsonObject();
		jsonObject.addProperty(StatsCollector.UP_TIME, ManagementFactory.getRuntimeMXBean().getUptime());
		jsonObject.addProperty(StatsCollector.START_TIME, ManagementFactory.getRuntimeMXBean().getStartTime());
		return jsonObject;
	}

	public static AdminApplication getAdminAppAdaptor(ApplicationContext appContext) {
		AdminApplication adaptor = null;

		if (appContext.containsBean(AntMediaApplicationAdapter.BEAN_NAME)) 
		{
			Object appHandler =appContext.getBean(AntMediaApplicationAdapter.BEAN_NAME);
			if (appHandler instanceof  AdminApplication) 
			{
				adaptor = (AdminApplication) appHandler;
			}
		}

		return adaptor;
	}

	public static AntMediaApplicationAdapter getAppAdaptor(ApplicationContext appContext) 
	{
		AntMediaApplicationAdapter adaptor = null;

		if (appContext.containsBean(AntMediaApplicationAdapter.BEAN_NAME)) 
		{
			Object appHandler =appContext.getBean(AntMediaApplicationAdapter.BEAN_NAME);
			if (appHandler instanceof  AntMediaApplicationAdapter) 
			{
				adaptor = (AntMediaApplicationAdapter) appHandler;
			}
		}

		return adaptor;
	}

	public static JsonObject getSystemResourcesInfo(Queue<IScope> scopes) 
	{
		JsonObject jsonObject = new JsonObject();
		jsonObject.addProperty(INSTANCE_ID, Launcher.getInstanceId());
		jsonObject.add(CPU_USAGE, getCPUInfoJSObject());
		jsonObject.add(JVM_MEMORY_USAGE, getJVMMemoryInfoJSObject());
		jsonObject.add(SYSTEM_INFO, getSystemInfoJSObject());
		jsonObject.add(SYSTEM_MEMORY_INFO, getSysteMemoryInfoJSObject());
		jsonObject.add(FILE_SYSTEM_INFO, getFileSystemInfoJSObject());
		jsonObject.add(JVM_NATIVE_MEMORY_USAGE, getJVMNativeMemoryInfoJSObject());
		
		jsonObject.add(SOFTWARE_VERSION, gson.toJsonTree(RestServiceBase.getSoftwareVersion()));

		//add gpu info 
		jsonObject.add(StatsCollector.GPU_USAGE_INFO, StatsCollector.getGPUInfoJSObject());

		//add ffmpeg build info 
		jsonObject.addProperty(StatsCollector.FFMPEG_BUILD_INFO, FFmpegUtilities.getBuildConfiguration());

		int localHlsViewers = 0;
		int localDashViewers = 0;
		int localWebRTCViewers = 0;
		int localWebRTCStreams = 0;
		int localStreams = 0;
		int encodersBlocked = 0;
		int encodersNotOpened = 0;
		int publishTimeoutError = 0;
		long dbQueryTimeMs = 0;
		int numberOfApps = 0;
		if (scopes != null) {
			for (Iterator<IScope> iterator = scopes.iterator(); iterator.hasNext();) { 
				IScope scope = iterator.next();
				localHlsViewers += getHLSViewers(scope);
				localDashViewers += getDASHViewers(scope);

				if( scope.getContext().getApplicationContext().containsBean(IWebRTCAdaptor.BEAN_NAME)) {
					IWebRTCAdaptor webrtcAdaptor = (IWebRTCAdaptor)scope.getContext().getApplicationContext().getBean(IWebRTCAdaptor.BEAN_NAME);
					localWebRTCStreams += webrtcAdaptor.getNumberOfLiveStreams();
					localWebRTCViewers += webrtcAdaptor.getNumberOfTotalViewers();
				}

				AntMediaApplicationAdapter adaptor = null;

				if ((adaptor = getAppAdaptor(scope.getContext().getApplicationContext())) != null)
				{
					encodersBlocked += adaptor.getNumberOfEncodersBlocked();
					encodersNotOpened += adaptor.getNumberOfEncoderNotOpenedErrors();
					publishTimeoutError += adaptor.getNumberOfPublishTimeoutError();
					localStreams += adaptor.getMuxAdaptors().size();
					dbQueryTimeMs += adaptor.getDataStore().getAverageQueryTimeMs();
					dbQueryTimeMs++; //increase 1 ms because it show 0 ms if there
					numberOfApps++;
				}
			}
		}
		
		if (numberOfApps > 0) {
			jsonObject.addProperty(StatsCollector.DB_AVERAGE_QUERY_TIME_MS, dbQueryTimeMs/numberOfApps);
		}

		//add local webrtc viewer size
		jsonObject.addProperty(StatsCollector.LOCAL_WEBRTC_LIVE_STREAMS, localWebRTCStreams);
		jsonObject.addProperty(StatsCollector.LOCAL_LIVE_STREAMS, localStreams);
		jsonObject.addProperty(StatsCollector.LOCAL_WEBRTC_VIEWERS, localWebRTCViewers);
		jsonObject.addProperty(StatsCollector.LOCAL_HLS_VIEWERS, localHlsViewers);	
		jsonObject.addProperty(StatsCollector.LOCAL_DASH_VIEWERS, localDashViewers);	
		jsonObject.addProperty(StatsCollector.ENCODERS_BLOCKED, encodersBlocked);
		jsonObject.addProperty(StatsCollector.ENCODERS_NOT_OPENED, encodersNotOpened);
		jsonObject.addProperty(StatsCollector.PUBLISH_TIMEOUT_ERRORS, publishTimeoutError);
		jsonObject.addProperty(StatsCollector.VERTX_WORKER_THREAD_QUEUE_SIZE, getVertWorkerQueueSizeStatic());
		jsonObject.addProperty(StatsCollector.WEBRTC_VERTX_WORKER_THREAD_QUEUE_SIZE, getWebRTCVertxWorkerQueueSizeStatic());

		//add timing info
		jsonObject.add(StatsCollector.SERVER_TIMING, getServerTime());

		return jsonObject;
	}
	
	public long getDBQueryAverageTimeMs() {
		long dbQueryTimeMs = 0;
		for (Iterator<IScope> iterator = scopes.iterator(); iterator.hasNext();) { 
			IScope scope = iterator.next();
			AntMediaApplicationAdapter adaptor = null;

			if ((adaptor = getAppAdaptor(scope.getContext().getApplicationContext())) != null) {
				dbQueryTimeMs += adaptor.getDataStore().getAverageQueryTimeMs();
			}
		}
		if (!scopes.isEmpty()) {
			return dbQueryTimeMs/scopes.size();
		}
		return 0;
	}

	private void startResourceHistory() {
		if (historySamplePeriod <= 0 || historySize <= 0) {
			return;
		}
		sampleResourceHistory();
		historyTimerId = getVertx().setPeriodic(historySamplePeriod, l -> sampleResourceHistory());
	}

	void sampleResourceHistory() {
		try {
			sampleNetwork();

			long totalMemory = SystemUtils.osTotalPhysicalMemory();
			long availableMemory = SystemUtils.osAvailableMemory();
			long usedMemory = availableMemory > 0 && availableMemory < totalMemory
					? totalMemory - availableMemory : SystemUtils.osInUsePhysicalMemory();
			int liveStreams = allAppsLiveStreams;
			resourceHistory.offer(new ResourceSample(
					cpuLoad,
					percent(usedMemory, totalMemory),
					percent(SystemUtils.osHDInUseSpace(null), SystemUtils.osHDTotalSpace(null)),
					percent(SystemUtils.jvmInUseMemory(), SystemUtils.jvmMaxMemory()),
					getDBQueryAverageTimeMs(),
					liveStreams >= 0 ? liveStreams : getLocalLiveStreamCount(),
					(int) Math.round(netOutMbps),
					(int) Math.round(netInMbps)));
			while (resourceHistory.size() > historySize) {
				resourceHistory.poll();
			}
		}
		catch (Exception e) {
			logger.warn("Cannot sample resource history: {}", e.getMessage());
		}
	}

	// Reads physical-NIC byte counters and derives the in/out rate since the previous sample.
	// First sample only seeds the baseline (no rate yet). Negative deltas (counter reset on a
	// NIC down/up or restart) clamp to 0 rather than emit a spike.
	private void sampleNetwork() {
		long[] totals = readPhysicalNetworkTotals();
		long rx = totals[0];
		long tx = totals[1];
		netUplinkMbps = totals[2];
		long now = System.nanoTime();
		if (prevNetRxBytes >= 0) {
			double seconds = (now - prevNetSampleNanos) / 1_000_000_000.0;
			if (seconds > 0) {
				netInMbps = Math.max(0, rx - prevNetRxBytes) * 8.0 / 1_000_000.0 / seconds;
				netOutMbps = Math.max(0, tx - prevNetTxBytes) * 8.0 / 1_000_000.0 / seconds;
			}
		}
		prevNetRxBytes = rx;
		prevNetTxBytes = tx;
		prevNetSampleNanos = now;
	}

	// Sums rx/tx bytes and link speed across physical interfaces only (see NET_DIR).
	// NOTE(container): inside Docker, eth0 is a veth with no /device entry, so a containerized
	// AMS reports zero throughput. Tracked as a future TODO until we settle container handling.
	private long[] readPhysicalNetworkTotals() {
		long rx = 0;
		long tx = 0;
		long speed = 0;
		File[] interfaces = NET_DIR.listFiles();
		if (interfaces != null) {
			for (File iface : interfaces) {
				if (!new File(iface, "device").exists()) {
					continue;
				}
				rx += readLongFile(new File(iface, "statistics/rx_bytes"));
				tx += readLongFile(new File(iface, "statistics/tx_bytes"));
				long s = readLongFile(new File(iface, "speed")); // Mbps; -1 or unreadable when link is down
				if (s > 0) {
					speed += s;
				}
			}
		}
		return new long[]{rx, tx, speed};
	}

	private static long readLongFile(File file) {
		try {
			String value = new String(Files.readAllBytes(Paths.get(file.getAbsolutePath()))).trim();
			return value.isEmpty() ? 0 : Long.parseLong(value);
		}
		catch (Exception e) {
			return 0;
		}
	}

	private int getLocalLiveStreamCount() {
		int liveStreams = 0;
		for (IScope scope : scopes) {
			AntMediaApplicationAdapter adaptor = getAppAdaptor(scope.getContext().getApplicationContext());
			if (adaptor != null) {
				liveStreams += adaptor.getMuxAdaptors().size();
			}
		}
		return liveStreams;
	}

	private static int percent(long used, long total) {
		if (total <= 0) {
			return 0;
		}
		return (int) Math.max(0, Math.min(100, used * 100 / total));
	}

	@Override
	public JsonObject getSystemResourcesHistory() {
		JsonObject history = new JsonObject();
		history.add(METRIC_HISTORY_CPU, series(s -> s.cpu));
		history.add(METRIC_HISTORY_MEMORY, series(s -> s.memory));
		history.add(METRIC_HISTORY_DISK, series(s -> s.disk));
		history.add(METRIC_HISTORY_HEAP, series(s -> s.heap));
		history.add(METRIC_HISTORY_DB_QUERY, series(s -> s.dbQueryMs));
		history.add(METRIC_HISTORY_LIVE_STREAMS, series(s -> s.liveStreams));
		history.add(METRIC_HISTORY_NET_OUT, series(s -> s.netOutMbps));
		history.add(METRIC_HISTORY_NET_IN, series(s -> s.netInMbps));
		return history;
	}

	@Override
	public JsonObject getNetworkStatus() {
		JsonObject json = new JsonObject();
		json.addProperty("outboundMbps", Math.round(netOutMbps * 10) / 10.0);
		json.addProperty("inboundMbps", Math.round(netInMbps * 10) / 10.0);
		json.addProperty("uplinkMbps", netUplinkMbps);
		return json;
	}

	private JsonArray series(ToLongFunction<ResourceSample> field) {
		JsonArray array = new JsonArray();
		resourceHistory.forEach(sample -> array.add(field.applyAsLong(sample)));
		return array;
	}

	private void startAppMetricsHistory() {
		if (appMetricsSamplePeriod <= 0 || appMetricsHistorySize <= 0) {
			return;
		}
		sampleAppMetricsAsync();
		appMetricsTimerId = getVertx().setPeriodic(appMetricsSamplePeriod, l -> sampleAppMetricsAsync());
	}

	// The reads hit each app's data store (blocking), so run them on a worker thread - ordered,
	// so a slow sample never overlaps the next - to keep the Vert.x event loop free.
	private void sampleAppMetricsAsync() {
		getVertx().executeBlocking(() -> {
			sampleAppMetrics();
			return null;
		}, true);
	}

	void sampleAppMetrics() {
		int liveStreams = 0;
		for (IScope scope : scopes) {
			// a room scope (rtmp://host/app/room) shares its app's data store, it would count the app twice
			if (scope.getType() != ScopeType.APPLICATION) {
				continue;
			}
			try {
				AntMediaApplicationAdapter adaptor = getAppAdaptor(scope.getContext().getApplicationContext());
				String appName = scope.getName();
				DataStore dataStore = adaptor != null ? adaptor.getDataStore() : null;
				if (appName == null || dataStore == null) {
					continue;
				}
				AppSample sample = new AppSample(dataStore.getTotalViewersCount(), (int) dataStore.getActiveBroadcastCount());
				liveStreams += sample.streams;
				Queue<AppSample> ring = appMetricsHistory.computeIfAbsent(appName, k -> new ConcurrentLinkedQueue<>());
				ring.offer(sample);
				while (ring.size() > appMetricsHistorySize) {
					ring.poll();
				}
			}
			catch (Exception e) {
				logger.warn("Cannot sample app metrics for {}: {}", scope.getName(), e.getMessage());
			}
		}
		allAppsLiveStreams = liveStreams;
	}

	@Override
	public JsonObject getAppMetricsHistory(String appName) {
		JsonObject history = new JsonObject();
		JsonArray viewers = new JsonArray();
		JsonArray streams = new JsonArray();
		Queue<AppSample> ring = appName != null ? appMetricsHistory.get(appName) : null;
		if (ring != null) {
			ring.forEach(sample -> {
				viewers.add(sample.viewers);
				streams.add(sample.streams);
			});
		}
		history.add(METRIC_HISTORY_VIEWERS, viewers);
		history.add(METRIC_HISTORY_STREAMS, streams);
		return history;
	}

	@Override
	public void addStreamSample(String appName, String streamId, PublishStatsEvent stats, int viewers, long timestampMs) {
		if (streamMetricsHistorySize <= 0 || appName == null || streamId == null || stats == null) {
			return;
		}
		streamMetricsHistory
			.computeIfAbsent(appName, k -> new ConcurrentHashMap<>())
			.computeIfAbsent(streamId, k -> new StreamHistory())
			.append(stats, viewers, timestampMs, streamMetricsHistorySize);
	}

	@Override
	public void removeStreamHistory(String appName, String streamId) {
		Map<String, StreamHistory> appStreams = appName != null ? streamMetricsHistory.get(appName) : null;
		if (appStreams != null && streamId != null) {
			appStreams.remove(streamId);
		}
	}

	@Override
	public StreamMetricsHistory getStreamMetricsHistory(String appName, String streamId) {
		Map<String, StreamHistory> appStreams = appName != null ? streamMetricsHistory.get(appName) : null;
		StreamHistory history = appStreams != null && streamId != null ? appStreams.get(streamId) : null;
		return history != null ? history.snapshot() : StreamMetricsHistory.empty();
	}

	private static class AppSample {
		final int viewers;
		final int streams;

		AppSample(int viewers, int streams) {
			this.viewers = viewers;
			this.streams = streams;
		}
	}

	// One stream's bounded sample ring plus the byte/time baseline used to derive instantaneous bitrate.
	// Appended single-threaded (one ingest per stream); the ring stays concurrent for the REST reader.
	private static class StreamHistory {
		private final Queue<StreamSample> samples = new ConcurrentLinkedQueue<>();
		private long lastTotalBytes = -1;
		private long lastTimestampMs = -1;

		void append(PublishStatsEvent stats, int viewers, long timestampMs, int maxSize) {
			long bitrate = 0;
			long byteDelta = stats.getTotalByteReceived() - lastTotalBytes;
			long msDelta = timestampMs - lastTimestampMs;
			// First sample only seeds the baseline; a counter reset (negative delta) or zero gap reads as 0.
			if (lastTotalBytes >= 0 && byteDelta > 0 && msDelta > 0) {
				bitrate = byteDelta * 8 * 1000 / msDelta;
			}
			lastTotalBytes = stats.getTotalByteReceived();
			lastTimestampMs = timestampMs;

			samples.offer(new StreamSample(bitrate, viewers, stats.getSpeed(), stats.getEncodingQueueSize(),
					stats.getDroppedPacketCountInIngestion(), stats.getDroppedFrameCountInEncoding(), stats.getPacketLostRatio()));
			while (samples.size() > maxSize) {
				samples.poll();
			}
		}

		StreamMetricsHistory snapshot() {
			List<StreamSample> snap = new ArrayList<>(samples);
			int n = snap.size();
			long[] bitrate = new long[n];
			int[] viewers = new int[n];
			double[] speed = new double[n];
			int[] encoderQueueSize = new int[n];
			int[] droppedPackets = new int[n];
			int[] droppedFrames = new int[n];
			double[] packetLostRatio = new double[n];
			for (int i = 0; i < n; i++) {
				StreamSample s = snap.get(i);
				bitrate[i] = s.bitrate;
				viewers[i] = s.viewers;
				speed[i] = s.speed;
				encoderQueueSize[i] = s.encoderQueueSize;
				droppedPackets[i] = s.droppedPackets;
				droppedFrames[i] = s.droppedFrames;
				packetLostRatio[i] = s.packetLostRatio;
			}
			return new StreamMetricsHistory(bitrate, viewers, speed, encoderQueueSize, droppedPackets, droppedFrames, packetLostRatio);
		}
	}

	private static class StreamSample {
		final long bitrate;
		final int viewers;
		final double speed;
		final int encoderQueueSize;
		final int droppedPackets;
		final int droppedFrames;
		final double packetLostRatio;

		StreamSample(long bitrate, int viewers, double speed, int encoderQueueSize,
				int droppedPackets, int droppedFrames, double packetLostRatio) {
			this.bitrate = bitrate;
			this.viewers = viewers;
			this.speed = speed;
			this.encoderQueueSize = encoderQueueSize;
			this.droppedPackets = droppedPackets;
			this.droppedFrames = droppedFrames;
			this.packetLostRatio = packetLostRatio;
		}
	}

	private static class ResourceSample {
		final int cpu;
		final int memory;
		final int disk;
		final int heap;
		final long dbQueryMs;
		final int liveStreams;
		final int netOutMbps;
		final int netInMbps;

		ResourceSample(int cpu, int memory, int disk, int heap, long dbQueryMs, int liveStreams, int netOutMbps, int netInMbps) {
			this.cpu = cpu;
			this.memory = memory;
			this.disk = disk;
			this.heap = heap;
			this.dbQueryMs = dbQueryMs;
			this.liveStreams = liveStreams;
			this.netOutMbps = netOutMbps;
			this.netInMbps = netInMbps;
		}
	}

	public int getLocalLiveStreams() {
		int count = 0;
		for (IScope scope : scopes) {
			AntMediaApplicationAdapter adaptor = getAppAdaptor(scope.getContext().getApplicationContext());
			if (adaptor != null) {
				count += adaptor.getMuxAdaptors().size();
			}
		}
		return count;
	}

	public int getLocalWebRTCLiveStreams() {
		return getWebRTCMetric(IWebRTCAdaptor::getNumberOfLiveStreams);
	}

	public int getLocalWebRTCViewers() {
		return getWebRTCMetric(IWebRTCAdaptor::getNumberOfTotalViewers);
	}

	/**
	 * @return players this node serves (WebRTC+HLS+DASH), edges pulling streams from it left out
	 */
	public int getLocalViewers() {
		int count = getWebRTCMetric(IWebRTCAdaptor::getNumberOfTotalViewersExcludingEdges);
		for (IScope scope : scopes) {
			ApplicationContext context = scope.getContext().getApplicationContext();
			for (String viewerStatsBeanName : List.of(HlsViewerStats.BEAN_NAME, DashViewerStats.BEAN_NAME)) {
				if (context.containsBean(viewerStatsBeanName)) {
					count += ((ViewerStats) context.getBean(viewerStatsBeanName)).getTotalViewerCountExcludingEdges();
				}
			}
		}
		return count;
	}

	/**
	 * @return average utilization of this node's GPUs, null when it has none
	 */
	public Integer getLocalGPUUtilization() {
		GPUUtils gpuUtils = GPUUtils.getInstance();
		OptionalDouble average = IntStream.range(0, gpuUtils.getDeviceCount()).map(gpuUtils::getGPUUtilization).filter(utilization -> utilization >= 0).average();
		return average.isPresent() ? (int) Math.round(average.getAsDouble()) : null;
	}

	/**
	 * @return this node's GPU model, "2x NVIDIA T4" for several of the same; null when it has none
	 */
	public String getLocalGPUModel() {
		GPUUtils gpuUtils = GPUUtils.getInstance();
		int deviceCount = gpuUtils.getDeviceCount();
		List<String> names = IntStream.range(0, deviceCount).mapToObj(gpuUtils::getDeviceName).filter(Objects::nonNull).distinct().toList();
		if (names.isEmpty()) {
			return null;
		}
		return names.size() == 1 && deviceCount > 1 ? deviceCount + "x " + names.get(0) : String.join(", ", names);
	}

	private int getWebRTCMetric(java.util.function.ToIntFunction<IWebRTCAdaptor> metric) {
		int count = 0;
		for (IScope scope : scopes) {
			ApplicationContext context = scope.getContext().getApplicationContext();
			if (context.containsBean(IWebRTCAdaptor.BEAN_NAME)) {
				count += metric.applyAsInt((IWebRTCAdaptor) context.getBean(IWebRTCAdaptor.BEAN_NAME));
			}
		}
		return count;
	}

	public int getLocalHLSViewers() {
		return scopes.stream().mapToInt(StatsCollector::getHLSViewers).sum();
	}

	public int getLocalDASHViewers() {
		return scopes.stream().mapToInt(StatsCollector::getDASHViewers).sum();
	}

	public int getEncodersBlocked() {
		return getAdaptorMetric(AntMediaApplicationAdapter::getNumberOfEncodersBlocked);
	}

	public int getEncodersNotOpened() {
		return getAdaptorMetric(AntMediaApplicationAdapter::getNumberOfEncoderNotOpenedErrors);
	}

	public int getPublishTimeoutErrors() {
		return getAdaptorMetric(AntMediaApplicationAdapter::getNumberOfPublishTimeoutError);
	}

	private int getAdaptorMetric(java.util.function.ToIntFunction<AntMediaApplicationAdapter> metric) {
		int count = 0;
		for (IScope scope : scopes) {
			AntMediaApplicationAdapter adaptor = getAppAdaptor(scope.getContext().getApplicationContext());
			if (adaptor != null) {
				count += metric.applyAsInt(adaptor);
			}
		}
		return count;
	}

	private static int getHLSViewers(IScope scope) {
		if (scope.getContext().getApplicationContext().containsBean(HlsViewerStats.BEAN_NAME)) {
			HlsViewerStats hlsViewerStats = (HlsViewerStats) scope.getContext().getApplicationContext().getBean(HlsViewerStats.BEAN_NAME);
			return hlsViewerStats.getTotalViewerCount();
		}
		return 0;
	}

	private static int getDASHViewers(IScope scope) {
		if (scope.getContext().getApplicationContext().containsBean(DashViewerStats.BEAN_NAME)) {
			DashViewerStats dashViewerStats = (DashViewerStats) scope.getContext().getApplicationContext().getBean(DashViewerStats.BEAN_NAME);
			return dashViewerStats.getTotalViewerCount();
		}
		return 0;
	}

	public void sendInstanceStats(Queue<IScope> scopes) {

		JsonObject jsonObject = getSystemResourcesInfo(scopes);

		jsonObject.addProperty(TIME, DateTimeFormatter.ISO_INSTANT.format(Instant.now()));
		jsonObject.addProperty(HOST_ADDRESS, hostAddress);
		jsonObject.addProperty(IP_ADDRESS, ServerSettings.getGlobalHostAddress());

		send2Kafka(jsonObject, INSTANCE_STATS_TOPIC_NAME); 
	}

	public void send2Kafka(String jsonString, String topicName) {
		ProducerRecord<Long, String> record = new ProducerRecord<>(topicName,
				jsonString);
		try {
			kafkaProducer.send(record).get();
		} 
		catch (ExecutionException e) {
			logger.error(ExceptionUtils.getStackTrace(e));
		} catch (InterruptedException e) {
			logger.error(ExceptionUtils.getStackTrace(e));
			Thread.currentThread().interrupt();
		}
	}

	public void send2Kafka(JsonElement jsonElement, String topicName) {
		send2Kafka(gson.toJson(jsonElement), topicName);
	}

	public void addCpuMeasurement(int systemCpuLoad, int processCpu) {
		cpuMeasurements.add(systemCpuLoad);
		if(cpuMeasurements.size() > windowSize) {
			cpuMeasurements.poll();
		}

		int total = 0;
		for (int msrmnt : cpuMeasurements) {
			total += msrmnt;
		}		
		StatsCollector.cpuLoad = total/cpuMeasurements.size();
		
		
		
		processCpuMeasurements.add(processCpu);
		if (processCpuMeasurements.size() > windowSize) {
			processCpuMeasurements.poll();
		}
		
		total = 0;
		for (int msrmnt : processCpuMeasurements) {
			total += msrmnt;
		}
		
		StatsCollector.processCpuLoad = total/processCpuMeasurements.size();
	}
	


	
	public int getMemoryLoad() {
		long availableMemory = SystemUtils.osAvailableMemory();
		long totalMemory = SystemUtils.osTotalPhysicalMemory();
		return (int) (((double)(totalMemory - availableMemory) / totalMemory) * 100);
	}
	
	public int getOSType() {
		return SystemUtils.OS_TYPE;
	}

	@Override
	public boolean enoughResource(){

		boolean enoughResource = false;

		// A limit of 100 disables CPU-based admission control. System CPU load is
		// capped at 100, so there is no higher value that could be configured to
		// disable the check while preserving the strict production threshold.
		if (getCpuLimit() == 100 || getCpuLoad() < getCpuLimit())
		{		
			if (getOSType() == SystemUtils.LINUX) {
				long memoryLoad = getMemoryLoad();
				enoughResource = memoryLoad < getMemoryLimit();
				if (!enoughResource)  
				{
					logger.error("Not enough resource. Due to memory limit. Memory usage should be less than %{} but it is %{}", getMemoryLimit(), memoryLoad);
				}
			}
			else {		
				int freeRam = getFreeRam();
				enoughResource = (freeRam > getMinFreeRamSize() || freeRam == -1) ;
				if (!enoughResource)  
				{
					logger.error("Not enough resource. Due to memory limit. Free memory should be more than {}MB but it is {}MB", getMinFreeRamSize(), freeRam);
				}
			}
		}
		else {
			logger.error("Not enough resource. Due to high cpu load: {} cpu limit: {}", cpuLoad, cpuLimit);
		}

		if (!enoughResource && StringUtils.isNotBlank(webhookURL)) {

			logger.info("Setting timer to call high resource usage hook.");
			vertx.setTimer(10, e -> 
			{ 
				try {
					JsonObject jsonObject = new JsonObject();
					jsonObject.addProperty("action", HOOK_HIGH_RESOURCE_USAGE);
					jsonObject.addProperty("host", hostAddress);
					jsonObject.addProperty("resourceInfo", getSystemResourcesInfo(scopes).toString());
					
					sendPOST(webhookURL, jsonObject);
				} catch (Exception ex) {
					//Make Exception generic
					logger.error(ExceptionUtils.getStackTrace(ex));
				}
			});
		}

		return enoughResource; 
	}


	public void sendUnexpectedShutdownHook(List<String> appNames) 
	{

		logger.info("Setting timer to call unexpected server shutdown hook.");
		vertx.setTimer(10, e -> {
			JsonObject jsonObject = new JsonObject();
			jsonObject.addProperty("action", HOOK_HIGH_RESOURCE_USAGE);
			jsonObject.addProperty("host", hostAddress);
			jsonObject.addProperty("appNames", String.join(",", appNames));
			try {
				sendPOST(webhookURL, jsonObject);
			} catch (Exception ex) {
				//Make Exception generic
				logger.error(ExceptionUtils.getStackTrace(ex));
			}
		});

	}


	public int sendPOST(String url, JsonObject json) throws IOException {

		int statusCode = -1;
		try (CloseableHttpClient httpClient = getHttpClient()) {
			HttpPost httpPost = new HttpPost(url);
			RequestConfig requestConfig = RequestConfig.custom()
					.setConnectTimeout(2000)
					.setConnectionRequestTimeout(2000)
					.setSocketTimeout(2000)
					.build();
			httpPost.setConfig(requestConfig);

			// Convert the variables map to a JSON object


			// Set the post request header and entity
			httpPost.setHeader(HttpHeaders.CONTENT_TYPE, ContentType.APPLICATION_JSON.getMimeType());
			httpPost.setEntity(new StringEntity(json.toString()));

			try (CloseableHttpResponse httpResponse = httpClient.execute(httpPost)) {
				logger.info("POST Response Status:: {}", httpResponse.getStatusLine().getStatusCode());
				statusCode = httpResponse.getStatusLine().getStatusCode();				
			}
		}

		return statusCode;
	}



	@Override
	public int getFreeRam() {
		long availableMemory = SystemUtils.osAvailableMemory();
		if (availableMemory != 0) {
			return (int)SystemUtils.convertByteSize(availableMemory, "MB");
		}
		return -1;
	}

	@Override
	public int getMinFreeRamSize() {
		return minFreeRamSize;
	}

	public void setMinFreeRamSize(int ramLimit) {
		this.minFreeRamSize = ramLimit;
	}

	public void setCpuLoad(int cpuLoad) {
		StatsCollector.cpuLoad = cpuLoad;
	}

	@Override
	public int getCpuLoad() {
		return cpuLoad;
	}
	
	public static int getProcessCpuLoad() {
		return processCpuLoad;
	}


	public int getWindowSize() {
		return windowSize;
	}


	public void setWindowSize(int windowSize) {
		this.windowSize = windowSize;
	}


	public Vertx getVertx() {
		return vertx;
	}


	public void setVertx(Vertx vertx) {
		this.vertx = vertx;
		vertXMetrics= MetricsService.create(vertx);
	}

	public void setWebRTCVertx(Vertx webRTCVertx) {
		this.webRTCVertx = webRTCVertx;
		webRTCVertxMetrics =  MetricsService.create(webRTCVertx);
	}


	public void setCpuLimit(int cpuLimit) {
		if (cpuLimit > 100) {
			this.cpuLimit = 100;
		}
		else if (cpuLimit < 10) {
			this.cpuLimit = 10;
		}
		else {
			this.cpuLimit = cpuLimit;
		}
	}

	@Override
	public int getCpuLimit() {
		return cpuLimit;
	}

	@Override
	public void setApplicationContext(org.springframework.context.ApplicationContext applicationContext)
			throws BeansException {
		IServer server = (IServer) applicationContext.getBean(IServer.ID);
		server.addListener(new IScopeListener() {

			@Override
			public void notifyScopeRemoved(IScope scope) {
				scopes.remove(scope);
				appMetricsHistory.remove(scope.getName());
				streamMetricsHistory.remove(scope.getName());
			}

			@Override
			public void notifyScopeCreated(IScope scope) {
				scopes.add(scope);
				// Seed a zero entry. the first sample is a period away.
				if (appMetricsHistorySize > 0) {
					appMetricsHistory.computeIfAbsent(scope.getName(), k -> new ConcurrentLinkedQueue<>()).offer(new AppSample(0, 0));
				}
			}
		});

		ServerSettings serverSettings = (ServerSettings) applicationContext.getBean(ServerSettings.BEAN_NAME);
		heartBeatEnabled = serverSettings.isHeartbeatEnabled();
		hostAddress = serverSettings.getHostAddress();
		measurementPeriod = serverSettings.getCpuMeasurementPeriodMs();
		windowSize = serverSettings.getCpuMeasurementWindowSize();
		historySamplePeriod = serverSettings.getMetricsHistorySamplePeriodMs();
		historySize = serverSettings.getMetricsHistorySize();
		appMetricsSamplePeriod = serverSettings.getAppMetricsHistorySamplePeriodMs();
		appMetricsHistorySize = serverSettings.getAppMetricsHistorySize();
		streamMetricsHistorySize = serverSettings.getStreamMetricsHistorySize();
		marketplace = serverSettings.getMarketplace();
		webhookURL = serverSettings.getServerStatusWebHookURL();

		licenseService = (ILicenceService) applicationContext.getBean(ILicenceService.BEAN_NAME);

		setVertx((Vertx) applicationContext.getBean(IAntMediaStreamHandler.VERTX_BEAN_NAME));


		setWebRTCVertx((Vertx) applicationContext.getBean(WebSocketCommunityHandler.WEBRTC_VERTX_BEAN_NAME));
		
	}

	public int getStaticSendPeriod() {
		return staticSendPeriod;
	}

	public void setStaticSendPeriod(int staticSendPeriod) {
		this.staticSendPeriod = staticSendPeriod;
	}

	public void setKafkaProducer(Producer<Long, String> kafkaProducer) {
		this.kafkaProducer = kafkaProducer;
	}

	public String getKafkaBrokers() {
		return kafkaBrokers;
	}

	public void setKafkaBrokers(String kafkaBrokers) {
		this.kafkaBrokers = kafkaBrokers;
	}

	public void setScopes(Queue<IScope> scopes) {
		this.scopes = scopes;
	}

	public void cancelHeartBeat() {
		vertx.cancelTimer(hearbeatPeriodicTask);
	}

	public boolean isHeartBeatEnabled() {
		return heartBeatEnabled;
	}

	public void setHeartBeatEnabled(boolean heartBeatEnabled) {
		this.heartBeatEnabled = heartBeatEnabled;
	}

	public int getHeartbeatPeriodMs() {
		return heartbeatPeriodMs;
	}

	public void setHeartbeatPeriodMs(int heartbeatPeriodMs) {
		this.heartbeatPeriodMs = heartbeatPeriodMs;
	}

	@Override
	public void destroy() throws Exception {
		if(logger != null) {
			logger.info("Shutting down stats collector ");
		}

		if (heartBeatEnabled) 
		{  
			//send session end if heartBeatEnabled 
			if(logger != null) {
				logger.info("Ending analytic session");
			}
		}
		vertx.close();
		webRTCVertx.close();
		if(logger != null) {
			logger.info("Closing vertx ");
		}

	}

	public int getMeasurementPeriod() {
		return measurementPeriod;
	}

	public void startAnalytic() {

		String instanceId = Launcher.getInstanceId();

		JsonObject instance = new JsonObject();
		instance.addProperty(INSTANCE_ID, instanceId);
		instance.addProperty(INSTANCE_TYPE, getVersion().getVersionType());
		instance.addProperty(INSTANCE_VERSION, getVersion().getVersionName());
		instance.addProperty(INSTANCE_BUILD_NUMBER, getVersion().getBuildNumber());
		instance.addProperty(MARKETPLACE_NAME, marketplace);


		instance.addProperty(USER_EMAIL, getUserEmail());

		if (RestServiceBase.isEnterprise()) 
		{
			Licence lastLicenseStatus = licenseService.getLastLicenseStatus();
			String status = "invalid";
			if (lastLicenseStatus != null) 
			{
				status = lastLicenseStatus.getStatus();
			}
			instance.addProperty(LICENSE_VALID, status);
		}

		try (CloseableHttpClient client = getHttpClient())
		{
			HttpRequestBase post = (HttpRequestBase)RequestBuilder.post().setUri("https://us-central1-ant-media-server-analytics.cloudfunctions.net/sendHeartbeat").setHeader(HttpHeaders.CONTENT_TYPE, "application/json")
					.setEntity(new StringEntity(instance.toString())).build();

			RequestConfig requestConfig = RequestConfig.custom().setConnectTimeout(2 * 1000).setSocketTimeout(5*1000).build();

			post.setConfig(requestConfig);

			client.execute(post);

		}catch (IOException e) {
			logger.error("Couldn't connect Ant Media Server Analytics");
		} 
	}

	public void setUserEmail(String userEmail) {
		this.userEmail = userEmail;
	}

	public String getUserEmail() 
	{
		if (userEmail == null) 
		{
			for (Iterator<IScope> iterator = scopes.iterator(); iterator.hasNext();) 
			{ 
				IScope scope = iterator.next();


				AdminApplication adaptor = null;

				if ((adaptor = getAdminAppAdaptor(scope.getContext().getApplicationContext())) != null)
				{
					AbstractConsoleDataStore dataStore = adaptor.getDataStoreFactory().getDataStore();

					List<User> userList = dataStore.getUserList();

					userEmail = findAdminUser(userList);
					break;
				}
			}
		}
		return userEmail;
	}

	private String findAdminUser(List<User> userList) {

		String email = null;
		for (Iterator<User> iterator2 = userList.iterator(); iterator2.hasNext();) 
		{
			User user = iterator2.next();
			Map appNameUserType = user.getAppNameUserType();

			if ((user.getUserType() == UserType.ADMIN && CommonRestService.SCOPE_SYSTEM.equals(user.getScope())) ||
				(appNameUserType != null && appNameUserType.containsKey(CommonRestService.SCOPE_SYSTEM) && appNameUserType.get(CommonRestService.SCOPE_SYSTEM).equals(UserType.ADMIN))

			)
			{
				email = user.getEmail();
				break;
			}
		}
		return email;
	}

	public CloseableHttpClient getHttpClient() {
		return  HttpClients.custom().setRedirectStrategy(new LaxRedirectStrategy())
				.build();
	}

	public long getUnexpectedShutDownDelayMs() {
		return unexpectedShutDownDelayMs;
	}

	public void setUnexpectedShutDownDelayMs(long unexpectedShutDownDelayMs) {
		this.unexpectedShutDownDelayMs = unexpectedShutDownDelayMs;
	}

	public void setWebhookURL(String webhookURL) {
		this.webhookURL = webhookURL;
	}

	@Override
	public int getMemoryLimit() {
		return memoryLimit;
	}

	public void setMemoryLimit(int memoryLimit) {
		if (memoryLimit > 100) {
			this.memoryLimit = 100;
		}
		else if (memoryLimit < 10) {
			this.memoryLimit = 10;
		}
		else {
			this.memoryLimit = memoryLimit;
		}
		
	}
	
	public Version getVersion() {
		if (version == null) {
			version = RestServiceBase.getSoftwareVersion();
		}
		return version;
	}


}
