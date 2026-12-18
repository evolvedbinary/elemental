/*
 * eXist-db Open Source Native XML Database
 * Copyright (C) 2001 The eXist-db Authors
 *
 * info@exist-db.org
 * http://www.exist-db.org
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 2.1 of the License, or (at your option) any later version.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this library; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301  USA
 */

package org.exist.storage.xyz.elemental.otel;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.api.metrics.ObservableLongCounter;
import io.opentelemetry.api.metrics.ObservableLongGauge;
import io.opentelemetry.api.metrics.ObservableLongMeasurement;
import io.opentelemetry.instrumentation.log4j.appender.v2_17.OpenTelemetryAppender;
import io.opentelemetry.sdk.metrics.SdkMeterProviderBuilder;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.exist.Version;
import org.exist.management.impl.DiskUsage;
import org.exist.management.impl.SanityReport;
import org.exist.repo.ExistRepository;
import org.exist.storage.BrokerPool;
import org.exist.storage.BrokerPoolService;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.exporter.otlp.logs.OtlpGrpcLogRecordExporter;
import io.opentelemetry.exporter.otlp.metrics.OtlpGrpcMetricExporter;
import io.opentelemetry.exporter.otlp.trace.OtlpGrpcSpanExporter;
import io.opentelemetry.instrumentation.runtimetelemetry.RuntimeTelemetry;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.logs.SdkLoggerProvider;
import io.opentelemetry.sdk.logs.SdkLoggerProviderBuilder;
import io.opentelemetry.sdk.logs.export.BatchLogRecordProcessor;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.export.PeriodicMetricReader;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SdkTracerProviderBuilder;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import org.exist.storage.BrokerPoolServiceException;
import org.exist.storage.cache.CacheInfo;
import org.exist.storage.lock.LockTable;
import org.exist.util.Configuration;
import org.exist.util.Configuration.TelemetryExporter;
import org.exist.util.Configuration.TelemetryData;
import org.exist.util.XMLReaderPool;
import org.expath.pkg.repo.Package;
import org.expath.pkg.repo.Packages;

import javax.annotation.Nullable;
import javax.management.JMException;
import javax.management.MBeanServer;
import javax.management.MalformedObjectNameException;
import javax.management.ObjectName;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.function.ToIntFunction;

import static io.opentelemetry.api.common.AttributeKey.stringKey;

public class OpenTelemetryBrokerPoolService implements BrokerPoolService {
        private static final Logger LOG = LogManager.getLogger(Configuration.class); // Logger

        // org.exist.util.Configuration properties
        public final static String SERVICE_NAME = "service-name";
        public final static String HOST_NAME = "host-name";
        public final static String TELEMETRY_ELEMENT_NAME = "telemetry";
        public final static String TELEMETRY_EXPORTERS_ELEMENT_NAME = "telemetry.exporters";
        public final static String EXPORTERS_ELEMENT_NAME = "exporters";
        public final static String EXPORT_ELEMENT_NAME = "export";
        public final static String PROTOCOL = "protocol";
        public final static String ENABLED = "enabled";
        public final static String INTERVAL = "interval";
        public final static String COLLECTOR_URI = "collector-uri";

        @Nullable
        private OpenTelemetrySdk openTelemetrySdk = null;
        @Nullable
        private RuntimeTelemetry runtimeTelemetry = null;
        private TelemetryData telemetryData;

        private static final AttributeKey<String> PACKAGE_NAME = stringKey("elemental.expath.package.name");
        private static final AttributeKey<String> PACKAGE_ABBREV = stringKey("elemental.expath.package.abbrev");
        private static final AttributeKey<String> PACKAGE_VERSION = stringKey("elemental.expath.package.version");
        private static final AttributeKey<String> DATABASE_STATE = stringKey("elemental.database.state");
        private static final AttributeKey<String> CACHE_NAME = stringKey("elemental.cache.name");
        private static final AttributeKey<String> CACHE_TYPE = stringKey("elemental.cache.type");
        private static final AttributeKey<String> SANITY_STATE = stringKey("elemental.sanity.state");

        @Nullable
        private ObservableLongGauge expathPackagesGauge = null;
        private final List<ObservableLongGauge> brokerPoolGauges = new ArrayList<>();
        private final List<ObservableLongCounter> brokerPoolCounters = new ArrayList<>();

        private List<PeriodicMetricReader> periodicMetricReaderList = new ArrayList<>();
        private List<BatchLogRecordProcessor> logRecordProcessorList = new ArrayList<>();
        private List<BatchSpanProcessor> spanProcessorList = new ArrayList<>();

        @Override
        public void configure(final Configuration configuration) throws BrokerPoolServiceException {
                this.telemetryData = (TelemetryData) configuration.getProperty("telemetry");
                final List<TelemetryExporter> telemetryExporters = (List<TelemetryExporter>) configuration
                                .getProperty("telemetry.exporters");

                if (telemetryExporters == null) {
                        return;
                }
                // for each config of the list we need to build one
                for (TelemetryExporter exporter : telemetryExporters) {
                        if (!exporter.enabled()) {
                                continue;
                        }
                        // TODO(YB) choose the right PeriodicMetricReader based on protocol
                        final PeriodicMetricReader periodicMetricReader = PeriodicMetricReader.builder(
                                        OtlpGrpcMetricExporter.builder()
                                                        .setEndpoint(String.valueOf(exporter.collecctorUri()))
                                                        .build())
                                        .setInterval(exporter.interval())
                                        .build();
                        this.periodicMetricReaderList.add(periodicMetricReader);
                        final BatchLogRecordProcessor logRecordProcessor = BatchLogRecordProcessor.builder(
                                        OtlpGrpcLogRecordExporter.builder()
                                                        .setEndpoint(String.valueOf(exporter.collecctorUri()))
                                                        .build())
                                        .build();
                        this.logRecordProcessorList.add(logRecordProcessor);
                        final BatchSpanProcessor spanProcessor = BatchSpanProcessor.builder(
                                        OtlpGrpcSpanExporter.builder()
                                                        .setEndpoint(String.valueOf(exporter.collecctorUri()))
                                                        .build())
                                        .build();
                        this.spanProcessorList.add(spanProcessor);
                }

        }

        @Override
        public void prepare(final BrokerPool brokerPool) throws BrokerPoolServiceException {
                // Skip when there's nothing to export
                if (periodicMetricReaderList.isEmpty()) {
                        return;
                }

                // if there is no service name configured, use the instance id (i.e. brokerPool
                // id)
                if (telemetryData.serviceName() == null) {
                        this.telemetryData = new TelemetryData(brokerPool.getId(), telemetryData.hostName());
                }

                // TODO(YB) development.enviremnt dev prod //todo read the docs

                final Resource resource = Resource.getDefault().merge(
                                Resource.create(buildGeneralMetricsAttributes()));

                final SdkMeterProviderBuilder meterProviderBuilder = SdkMeterProvider.builder().setResource(resource);

                for (PeriodicMetricReader periodicMetricReader : periodicMetricReaderList) {
                        meterProviderBuilder.registerMetricReader(periodicMetricReader);
                }

                final SdkMeterProvider meterProvider = meterProviderBuilder.build();

                final SdkLoggerProviderBuilder loggerProviderBuilder = SdkLoggerProvider.builder()
                                .setResource(resource);

                for (BatchLogRecordProcessor logRecordProcessor : logRecordProcessorList) {
                        loggerProviderBuilder.addLogRecordProcessor(logRecordProcessor);
                }

                final SdkLoggerProvider loggerProvider = loggerProviderBuilder.build();

                final SdkTracerProviderBuilder tracerProviderBuilder = SdkTracerProvider.builder()
                                .setResource(resource);

                for (BatchSpanProcessor spanProcessor : spanProcessorList) {
                        tracerProviderBuilder.addSpanProcessor(spanProcessor);
                }

                final SdkTracerProvider tracerProvider = tracerProviderBuilder.build();

                this.openTelemetrySdk = OpenTelemetrySdk.builder()
                                .setMeterProvider(meterProvider)
                                .setLoggerProvider(loggerProvider)
                                .setTracerProvider(tracerProvider)
                                .buildAndRegisterGlobal();

                // register the JVM instruments
                this.runtimeTelemetry = RuntimeTelemetry.create(this.openTelemetrySdk);
                // Register the log4j Appender
                OpenTelemetryAppender.install(this.openTelemetrySdk);

                buildAndRegisterMetrics(brokerPool, openTelemetrySdk.getMeter("xyz.elemental.otel"));
        }

        private static void recordInstalledPackages(final BrokerPool brokerPool,
                        final ObservableLongMeasurement measurement) {
                final Optional<ExistRepository> repo = brokerPool.getExpathRepo();
                if (repo.isEmpty()) {
                        return;
                }

                final List<Packages> installed;
                try {
                        installed = new ArrayList<>(repo.get().getParentRepo().listPackages());
                } catch (final RuntimeException e) {
                        LOG.warn("Unable to list installed EXPath packages for telemetry: {}", e.getMessage());
                        return;
                }

                for (final Packages packages : installed) {
                        for (final Package pkg : packages.packages()) {
                                measurement.record(1, Attributes.of(
                                                PACKAGE_NAME, pkg.getName(),
                                                PACKAGE_ABBREV, pkg.getAbbrev(),
                                                PACKAGE_VERSION, pkg.getVersion()));
                        }
                }
        }

        /**
         * Build the general attributes, these will get attached to every
         * metric,log,trace we send
         *
         * @return Attributes to be attached
         */
        private Attributes buildGeneralMetricsAttributes() {
                return Attributes.builder()
                                .put(stringKey("service.name"), telemetryData.serviceName())
                                .put(stringKey("host.name"), telemetryData.hostName())
                                .put(stringKey("service.version"), Version.getVersion())
                                .put(stringKey("java.version"), System.getProperty("java.specification.version"))
                                .put(stringKey("elemental.git.commit"), Version.getGitCommit())
                                // TODO(YB): Adam asked us to keep these attributes out of the list, but we
                                // still need to confirm if we need to send them elsewhere
                                // .put(stringKey("elemental.vendor"),
                                // SystemProperties.getInstance().getSystemProperty("vendor"))
                                // .put(stringKey("elemental.vendor.url"),
                                // SystemProperties.getInstance().getSystemProperty("vendor-url"))
                                .build();
        }

        /**
         * Build and register all the Elemental specific metrics.
         *
         * @param brokerPool the broker pool the metrics are read from
         * @param meter      the meter used to create the instruments
         */
        private void buildAndRegisterMetrics(final BrokerPool brokerPool, final Meter meter) {
                // TODO(YB): here's the full list of metrics we are planning on sending
                // 1. Expath packages
                registerExpathPackageMetrics(brokerPool, meter);
                // 2. Inherited from org.exist.management.impl.JMXAgent.initDBInstance
                // a. Database
                registerDatabaseMetrics(brokerPool, meter);
                // b. LockTable
                registerLockTableMetrics(brokerPool, meter);
                // c. SanityReport
                registerSanityReportMetrics(brokerPool, meter);
                // d. DiskUsage
                registerDiskUsageMetrics(brokerPool, meter);
                // e. ProcessReport
                registerProcessReportMetrics(brokerPool, meter);
                // f. BinaryValues (Nothing in here)
                // j. CollectionCache
                registerCollectionCacheMetrics(brokerPool, meter);
                // 3. other metrics
                // a. Transactions
                registerTransactionsMetrics(brokerPool, meter);
                // b. CacheManager (registered by DefaultCacheManager)
                registerCacheManagerMetrics(brokerPool, meter);
                // c. XMLReaderPool
                registerXMLReaderPoolMetrics(brokerPool, meter);
                // per file cache
                registerFileCacheMetrics(brokerPool, meter);
        }

        /**
         * 1. Installed EXPath packages.
         */
        private void registerExpathPackageMetrics(final BrokerPool brokerPool, final Meter meter) {
                this.expathPackagesGauge = meter.gaugeBuilder("elemental.expath.packages")
                                .ofLongs()
                                .setDescription("Installed EXPath packages")
                                .buildWithCallback(measurement -> recordInstalledPackages(brokerPool, measurement));
        }

        /**
         * Per file cache. Mirrors {@link org.exist.management.Cache}.
         */
        private void registerFileCacheMetrics(final BrokerPool brokerPool, final Meter meter) {
                // Size
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.cache_manager.cache.size")
                                .ofLongs()
                                .setUnit("{page}")
                                .setDescription("Pages the page cache can hold")
                                .buildWithCallback(measurement -> registerSingleFileCacheMetrics(brokerPool, measurement,
                                                cacheInfo -> cacheInfo.getBuffers())));

                // Used
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.cache_manager.cache.used")
                                .ofLongs()
                                .setUnit("{page}")
                                .setDescription("Pages currently held by the page cache")
                                .buildWithCallback(measurement -> registerSingleFileCacheMetrics(brokerPool, measurement,
                                                cacheInfo -> cacheInfo.getUsedBuffers())));

                // Hits
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.cache_manager.cache.hits")
                                .ofLongs()
                                .setUnit("{request}")
                                .setDescription("Page cache lookups that returned a cached page")
                                .buildWithCallback(measurement -> registerSingleFileCacheMetrics(brokerPool, measurement,
                                                cacheInfo -> cacheInfo.getHits())));

                // Fails
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.cache_manager.cache.misses")
                                .ofLongs()
                                .setUnit("{request}")
                                .setDescription("Page cache lookups that did not find a cached page")
                                .buildWithCallback(measurement -> registerSingleFileCacheMetrics(brokerPool, measurement,
                                                cacheInfo -> cacheInfo.getFails())));
        }

        private static void registerSingleFileCacheMetrics(final BrokerPool brokerPool,
                        final ObservableLongMeasurement measurement, final ToIntFunction<CacheInfo> value) {
                final List<CacheInfo> cachesInfo = new ArrayList<>(brokerPool.getCacheManager().getCachesInfo());
                for (final CacheInfo cacheInfo : cachesInfo) {
                        measurement.record(value.applyAsInt(cacheInfo), Attributes.of(
                                        CACHE_NAME, cacheInfo.getName(),
                                        CACHE_TYPE, cacheInfo.getType().name()));
                }
        }

        /**
         * 2a. Mirrors {@link org.exist.management.impl.Database}: broker pool and
         * uptime.
         */
        private void registerDatabaseMetrics(final BrokerPool brokerPool, final Meter meter) {
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.broker.active")
                                .ofLongs()
                                .setDescription("Active brokers")
                                .buildWithCallback(measurement -> measurement.record(brokerPool.countActiveBrokers())));

                brokerPoolGauges.add(meter.gaugeBuilder("elemental.broker.available")
                                .ofLongs()
                                .setDescription("Brokers available to serve requests")
                                .buildWithCallback(measurement -> measurement.record(brokerPool.available())));

                brokerPoolGauges.add(meter.gaugeBuilder("elemental.broker.total")
                                .ofLongs()
                                .setDescription("Total brokers in the pool")
                                .buildWithCallback(measurement -> measurement.record(brokerPool.total())));

                brokerPoolGauges.add(meter.gaugeBuilder("elemental.broker.max")
                                .ofLongs()
                                .setDescription("Maximum number of brokers allowed in the pool")
                                .buildWithCallback(measurement -> measurement.record(brokerPool.getMax())));

                final long startupTimeMillis = brokerPool.getStartupTime().getTimeInMillis();
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.database.uptime")
                                .ofLongs()
                                .setUnit("ms")
                                .setDescription("Time since the database instance started")
                                .buildWithCallback(measurement -> measurement
                                                .record(System.currentTimeMillis() - startupTimeMillis)));

                brokerPoolGauges.add(meter.gaugeBuilder("elemental.database.memory.reserved")
                                .ofLongs()
                                .setUnit("By")
                                .setDescription("Memory reserved by the database, excluding the cache manager's current size")
                                .buildWithCallback(measurement -> measurement.record(brokerPool.getReservedMem())));

                brokerPoolGauges.add(meter.gaugeBuilder("elemental.database.memory.cache")
                                .ofLongs()
                                .setUnit("By")
                                .setDescription("Maximum memory the cache manager may use for page caches")
                                .buildWithCallback(measurement -> measurement
                                                .record(brokerPool.getCacheManager().getTotalMem())));

                brokerPoolGauges.add(meter.gaugeBuilder("elemental.database.memory.collection_cache")
                                .ofLongs()
                                .setUnit("By")
                                .setDescription("Maximum memory the collection cache may use")
                                .buildWithCallback(
                                                measurement -> measurement.record(
                                                                brokerPool.getCollectionsCache().getMaxCacheSize())));

                brokerPoolGauges.add(meter.gaugeBuilder("elemental.database.status")
                                .ofLongs()
                                .setDescription("Current state of the database instance, reported as 1 with the state as an attribute")
                                .buildWithCallback(measurement -> measurement.record(1,
                                                Attributes.of(DATABASE_STATE, brokerPool.getStatus()))));
        }

        /**
         * 2d. Mirrors {@link org.exist.management.impl.DiskUsage}
         */
        private void registerDiskUsageMetrics(BrokerPool brokerPool, Meter meter) {
                final DiskUsage diskUsage = new DiskUsage(brokerPool);

                // DataDirectoryTotalSpace
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.disk.total")
                                .ofLongs()
                                .setUnit("By")
                                .setDescription("Total space of the file store holding the directory")
                                .buildWithCallback(measurement -> measurement
                                                .record(diskUsage.getDataDirectoryTotalSpace())));

                // DataDirectoryUsableSpace
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.disk.usable")
                                .ofLongs()
                                .setUnit("By")
                                .setDescription("Usable space left")
                                .buildWithCallback(measurement -> measurement
                                                .record(diskUsage.getDataDirectoryUsableSpace())));

                // DataDirectoryUsedSpace
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.disk.used")
                                .ofLongs()
                                .setUnit("By")
                                .setDescription("Space used by the database files")
                                .buildWithCallback(measurement -> measurement
                                                .record(diskUsage.getDataDirectoryUsedSpace())));

                // JournalDirectoryTotalSpace
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.journal.disk.total")
                                .ofLongs()
                                .setUnit("By")
                                .setDescription("Total space of the file store holding the journal directory")
                                .buildWithCallback(measurement -> measurement
                                                .record(diskUsage.getJournalDirectoryTotalSpace())));

                // JournalDirectoryUsableSpace
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.journal.disk.usable")
                                .ofLongs()
                                .setUnit("By")
                                .setDescription("Usable space left")
                                .buildWithCallback(measurement -> measurement
                                                .record(diskUsage.getJournalDirectoryUsableSpace())));

                // JournalDirectoryUsedSpace
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.journal.disk.used")
                                .ofLongs()
                                .setUnit("By")
                                .setDescription("Space used by the journal files")
                                .buildWithCallback(measurement -> measurement
                                                .record(diskUsage.getJournalDirectoryUsedSpace())));

                // JournalDirectoryNumberOfFiles
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.journal.files")
                                .ofLongs()
                                .setUnit("{file}")
                                .setDescription("Number of journal files in the journal directory")
                                .buildWithCallback(measurement -> measurement
                                                .record(diskUsage.getJournalDirectoryNumberOfFiles())));
        }

        /**
         * 2e. Mirrors {@link org.exist.management.impl.ProcessReport}.
         */
        private void registerProcessReportMetrics(BrokerPool brokerPool, Meter meter) {
                // RunningQueries
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.process.queries.running")
                                .ofLongs()
                                .setUnit("{query}")
                                .setDescription("XQueries currently running")
                                .buildWithCallback(measurement -> measurement.record(
                                                brokerPool.getProcessMonitor().getRunningXQueries().length)));

                // RecentQueryHistory
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.process.queries.recent")
                                .ofLongs()
                                .setUnit("{query}")
                                .setDescription("XQueries kept in the recent query history")
                                .buildWithCallback(measurement -> measurement.record(
                                                brokerPool.getProcessMonitor().getRecentQueryHistory().length)));

                // TotalQueries
                brokerPoolCounters.add(meter.counterBuilder("elemental.process.queries.total")
                                .setUnit("{query}")
                                .setDescription("XQueries started since startup")
                                .buildWithCallback(measurement -> measurement.record(
                                                brokerPool.getProcessMonitor().getTotalQueries())));

                // FailedQueries
                brokerPoolCounters.add(meter.counterBuilder("elemental.process.queries.errors")
                                .setUnit("{query}")
                                .setDescription("XQueries that ended with an error since startup")
                                .buildWithCallback(measurement -> measurement.record(
                                                brokerPool.getProcessMonitor().getFailedQueries())));

                // RunningJobs
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.process.jobs.running")
                                .ofLongs()
                                .setUnit("{job}")
                                .setDescription("Internal jobs currently running")
                                .buildWithCallback(measurement -> measurement.record(
                                                brokerPool.getProcessMonitor().runningJobs().length)));

                // ScheduledJobs
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.process.jobs.scheduled")
                                .ofLongs()
                                .setUnit("{job}")
                                .setDescription("Jobs registered with the scheduler")
                                .buildWithCallback(measurement -> measurement.record(
                                                brokerPool.getScheduler().getScheduledJobs().size())));
        }

        /**
         * 2j. Mirrors {@link org.exist.management.impl.CollectionCache}.
         */
        private void registerCollectionCacheMetrics(BrokerPool brokerPool, Meter meter) {
                // Statistics.hitCount
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.collection_cache.hits")
                                .ofLongs()
                                .setUnit("{request}")
                                .setDescription("Collection cache lookups that returned a cached collection")
                                .buildWithCallback(measurement -> measurement.record(
                                                brokerPool.getCollectionsCache().getStatistics().getHitCount())));

                // Statistics.missCount
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.collection_cache.misses")
                                .ofLongs()
                                .setUnit("{request}")
                                .setDescription("Collection cache lookups that did not find a cached collection")
                                .buildWithCallback(measurement -> measurement.record(
                                                brokerPool.getCollectionsCache().getStatistics().getMissCount())));

                // Statistics.loadSuccessCount
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.collection_cache.loads.success")
                                .ofLongs()
                                .setUnit("{load}")
                                .setDescription("Collections successfully loaded into the collection cache")
                                .buildWithCallback(measurement -> measurement.record(
                                                brokerPool.getCollectionsCache().getStatistics()
                                                                .getLoadSuccessCount())));

                // Statistics.loadFailureCount
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.collection_cache.loads.failure")
                                .ofLongs()
                                .setUnit("{load}")
                                .setDescription("Collections that failed to load into the collection cache")
                                .buildWithCallback(measurement -> measurement.record(
                                                brokerPool.getCollectionsCache().getStatistics()
                                                                .getLoadFailureCount())));

                // Statistics.totalLoadTime
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.collection_cache.load_time")
                                .ofLongs()
                                .setUnit("ns")
                                .setDescription("Total time spent loading collections into the collection cache")
                                .buildWithCallback(measurement -> measurement.record(
                                                brokerPool.getCollectionsCache().getStatistics().getTotalLoadTime())));

                // Statistics.evictionCount
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.collection_cache.evictions")
                                .ofLongs()
                                .setUnit("{collection}")
                                .setDescription("Collections evicted from the collection cache")
                                .buildWithCallback(measurement -> measurement.record(
                                                brokerPool.getCollectionsCache().getStatistics().getEvictionCount())));

        }

        /**
         * 3a. Transactions, read from {@link org.exist.storage.txn.TransactionManager}.
         */
        private void registerTransactionsMetrics(final BrokerPool brokerPool, final Meter meter) {
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.transactions.active")
                                .ofLongs()
                                .setUnit("{transaction}")
                                .setDescription("Transactions currently active")
                                .buildWithCallback(measurement -> measurement.record(
                                                brokerPool.getTransactionManager().getActiveTransactions())));

                brokerPoolCounters.add(meter.counterBuilder("elemental.transactions.aborted")
                                .setUnit("{transaction}")
                                .setDescription("Transactions aborted since startup")
                                .buildWithCallback(measurement -> measurement.record(
                                                brokerPool.getTransactionManager().getAbortedTransactions())));
        }

        /**
         * 3b. Mirrors {@link org.exist.management.CacheManager}.
         */
        private void registerCacheManagerMetrics(BrokerPool brokerPool, Meter meter) {
                // CurrentSize
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.cache_manager.size")
                                .ofLongs()
                                .setUnit("By")
                                .setDescription("Memory currently used by all page caches")
                                .buildWithCallback(measurement -> measurement
                                                .record(brokerPool.getCacheManager().getCurrentSize())));

                // MaxTotal (reported in pages, converted to bytes)
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.cache_manager.max_total")
                                .ofLongs()
                                .setUnit("By")
                                .setDescription("Maximum memory all page caches together may use")
                                .buildWithCallback(measurement -> measurement
                                                .record(brokerPool.getCacheManager().getMaxTotal()
                                                                * brokerPool.getPageSize())));

                // MaxSingle (reported in pages, converted to bytes)
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.cache_manager.max_single")
                                .ofLongs()
                                .setUnit("By")
                                .setDescription("Maximum memory a single page cache may grow to")
                                .buildWithCallback(measurement -> measurement
                                                .record(brokerPool.getCacheManager().getMaxSingle()
                                                                * brokerPool.getPageSize())));
        }

        private void registerLockTableMetrics(final BrokerPool brokerPool, final Meter meter) {
                final LockTable lockTable = brokerPool.getLockManager().getLockTable();

                // same counts as Monex: one per locked resource (lock id), not per thread or per hold
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.lock_table.attempting")
                                .ofLongs()
                                .setDescription("Resources with threads waiting to acquire a lock")
                                .buildWithCallback(measurement -> measurement.record(lockTable.getAttempting().size())));

                brokerPoolGauges.add(meter.gaugeBuilder("elemental.lock_table.acquired")
                                .ofLongs()
                                .setDescription("Resources with a lock currently held")
                                .buildWithCallback(measurement -> measurement.record(lockTable.getAcquired().size())));
        }

        /**
         * 2c. Mirrors {@link org.exist.management.impl.SanityReport}.
         */
        private void registerSanityReportMetrics(final BrokerPool brokerPool, final Meter meter) {
                final MBeanServer server = ManagementFactory.getPlatformMBeanServer();
                final ObjectName name;
                try {
                        name = SanityReport.getName(brokerPool.getId());
                } catch (final MalformedObjectNameException e) {
                        LOG.warn("Unable to register SanityReport metrics: {}", e.getMessage(), e);
                        return;
                }

                // Status
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.sanity.status")
                                .ofLongs()
                                .setDescription("Current consistency check state, reported as 1 with the state as an attribute")
                                .buildWithCallback(measurement -> {
                                        if (readSanityAttribute(server, name, "Status") instanceof String status) {
                                                final String state = status.split(" - ", 2)[0];
                                                measurement.record(1, Attributes.of(SANITY_STATE, state));
                                        }
                                }));

                // Errors
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.sanity.errors")
                                .ofLongs()
                                .setUnit("{error}")
                                .setDescription("Errors reported by the last consistency check")
                                .buildWithCallback(measurement -> {
                                        if (readSanityAttribute(server, name, "Errors") instanceof Object[] errors) {
                                                measurement.record(errors.length);
                                        }
                                }));

                // LastCheckEnd
                brokerPoolGauges.add(meter.gaugeBuilder("elemental.sanity.last_check")
                                .ofLongs()
                                .setUnit("ms")
                                .setDescription("Time the last consistency check ended, in milliseconds since the epoch")
                                .buildWithCallback(measurement -> {
                                        if (readSanityAttribute(server, name, "LastCheckEnd") instanceof Date lastCheckEnd) {
                                                measurement.record(lastCheckEnd.getTime());
                                        }
                                }));
        }

        private static @Nullable Object readSanityAttribute(final MBeanServer server, final ObjectName name,
                        final String attribute) {
                try {
                        return server.isRegistered(name) ? server.getAttribute(name, attribute) : null;
                } catch (final JMException e) {
                        LOG.debug("Unable to read SanityReport attribute {}: {}", attribute, e.getMessage());
                        return null;
                }
        }

        private void registerXMLReaderPoolMetrics(final BrokerPool brokerPool, final Meter meter) {
                final XMLReaderPool parserPool = brokerPool.getXmlReaderPool();

                brokerPoolGauges.add(meter.gaugeBuilder("elemental.xml_reader_pool.active")
                                .ofLongs()
                                .setDescription("XML readers currently borrowed from the pool")
                                .buildWithCallback(measurement -> measurement.record(parserPool.getNumActive())));

                brokerPoolGauges.add(meter.gaugeBuilder("elemental.xml_reader_pool.idle")
                                .ofLongs()
                                .setDescription("XML readers idle in the pool")
                                .buildWithCallback(measurement -> measurement.record(parserPool.getNumIdle())));

                brokerPoolGauges.add(meter.gaugeBuilder("elemental.xml_reader_pool.waiters")
                                .ofLongs()
                                .setDescription("Threads waiting to borrow an XML reader")
                                .buildWithCallback(measurement -> measurement.record(parserPool.getNumWaiters())));

                brokerPoolGauges.add(meter.gaugeBuilder("elemental.xml_reader_pool.max_idle")
                                .ofLongs()
                                .setDescription("Maximum number of idle XML readers")
                                .buildWithCallback(measurement -> measurement.record(parserPool.getMaxIdle())));
        }

        @Override
        public void shutdown() {
                for (final ObservableLongGauge gauge : brokerPoolGauges) {
                        gauge.close();
                }
                brokerPoolGauges.clear();
                for (final ObservableLongCounter counter : brokerPoolCounters) {
                        counter.close();
                }
                brokerPoolCounters.clear();
                if (expathPackagesGauge != null) {
                        expathPackagesGauge.close();
                        expathPackagesGauge = null;
                }
                if (runtimeTelemetry != null) {
                        runtimeTelemetry.close();
                        runtimeTelemetry = null;
                }
                if (openTelemetrySdk != null) {
                        openTelemetrySdk.close();
                        openTelemetrySdk = null;
                }
        }
}
