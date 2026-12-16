package gov.epa.bencloud.server;

import java.io.File;
import java.io.IOException;
import java.util.Iterator;
import java.util.Map;

import org.geotools.api.data.DataStoreFinder;
import org.mariuszgromada.math.mxparser.License;
import org.pac4j.core.config.Config;
import org.pac4j.core.context.HttpConstants;
import org.pac4j.sparkjava.SecurityFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import gov.epa.bencloud.api.CrosswalksApi;
import gov.epa.bencloud.api.util.ApiUtil;
import gov.epa.bencloud.server.jobs.JobsUtil;
import gov.epa.bencloud.server.routes.ApiRoutes;
import gov.epa.bencloud.server.tasks.TaskWorker;
import gov.epa.bencloud.server.util.ApplicationUtil;
import gov.epa.bencloud.server.util.CorsUtil;
import gov.epa.bencloud.server.util.HostValidationUtil;
import gov.epa.bencloud.server.util.JsonEnvelopeUtil;
import spark.Request;
import spark.Service;
import spark.Spark;

public class BenCloudServer {
	
	private static final Logger log = LoggerFactory.getLogger(BenCloudServer.class);
	private static final Logger logAccess = LoggerFactory.getLogger("access");
	
	private static String applicationPath;
	
	public static void main(String[] args) {
		log.info("*** STARTING BenMAP API Server");

		try {
			ApplicationUtil.loadProperties("bencloud-server.properties");
			ApplicationUtil.loadProperties("bencloud-local.properties", true);
		} catch (IOException e) {
			log.error("Unable to load application properties", e);
			System.exit(-1);
		}

		try {
			if (!ApplicationUtil.validateProperties()) {
				log.error("properties are not all valid, application exiting");
				System.exit(-1);
			}
		} catch (IOException e) {
			log.error("Unable to validate application properties", e);
			System.exit(-1);
		}

		log.debug("max Task Workers: " + TaskWorker.getMaxTaskWorkers());
		
		ApplicationUtil.configureLogging();
			
		try {
			applicationPath = new File(".").getCanonicalPath();
		} catch (IOException e1) {
			log.error("Unable to set application path", e1);
		}
		
		License.iConfirmNonCommercialUse("US EPA");
		
		Service benCloudService = Service.ignite()
				.port(Integer.parseInt(ApplicationUtil.getProperty("server.port")))
				.threadPool(20);

		benCloudService.staticFiles.externalLocation(applicationPath + 
				ApplicationUtil.getProperties().getProperty("static.files.directory"));

		benCloudService.options("/*",
		        (request, response) -> {
		            CorsUtil.applyPreflightHeaders(request, response);
		            return "OK";
		        });

		final Config config = new BenCloudConfigFactory().build();

		HostValidationUtil.logConfiguration();

		benCloudService.before((request, response) -> {
			// DNS rebinding defense: refuse requests addressed to a hostname that isn't ours
			if (!HostValidationUtil.isRequestAllowed(request)) {
				response.type("application/json");
				benCloudService.halt(400, "{\"message\":\"Invalid Host header\"}");
			}

			CorsUtil.applyResponseHeaders(request, response);
			response.header("Content-Security-Policy", "default-src 'self';");
			
			String p = request.pathInfo().toLowerCase();
			if(p != null && !p.contains("/completed") && !p.contains("/pending")) {
				logAccess.info("{} REQUEST {} {}, uid: {}, ismemberof: {}", request.ip(),  request.requestMethod(), request.pathInfo(), request.headers("uid"), request.headers("ismemberof"));
			}

			//Exclude OPTIONS calls from security filter
			if(!request.requestMethod().equalsIgnoreCase(HttpConstants.HTTP_METHOD.OPTIONS.name())) {
				new SecurityFilter(config, "HeaderClient", "user").handle(request, response);
			}
		});
		
		benCloudService.after((request, response) -> {
			// JSON hijacking defense: never return a bare top-level array from a GET
			JsonEnvelopeUtil.wrapArrayBody(request, response);

			String p = request.pathInfo().toLowerCase();
			if(p != null && !p.contains("/completed") && !p.contains("/pending")) {
				logAccess.info("{} RESPONSE {} {}, uid: {}, ismemberof: {}, status: {}", request.ip(),  request.requestMethod(), request.pathInfo(), request.headers("uid"), request.headers("ismemberof"), response.status());
			}
		});

		Spark.exception(Exception.class, (exception, request, response) -> {
		    log.error("Spark exception thrown", exception);
		});
	
		int dbVersion = -999;
		try {
			dbVersion = ApiUtil.getDatabaseVersion();
		} catch (Exception e) {
			log.error("STARTUP FAILED: Unable to access database", e);
			System.exit(-1);
		}
		
		if(ApiUtil.minimumDbVersion > dbVersion) {
			log.error("STARTUP FAILED: Database version is " + dbVersion + " but must be at least " + ApiUtil.minimumDbVersion);
			System.exit(-1);
		}
		
		// CrosswalksApi.calculateAreaWeights(18, 28);

		new ApiRoutes(benCloudService);
		
		JobsUtil.startJobScheduler();
	
		// TESTING
	    Iterator it = DataStoreFinder.getAvailableDataStores();
	    while(it.hasNext()){
	      System.out.println("GeoTools available datastore: " + it.next());
	    }

		log.info("*** BenMAP API Server. Code version " + ApiUtil.appVersion + ", database version " + dbVersion + " ***");

	}
	
	public static String getPostParameterValue(Request req, String name) {
		
		String value = null;
		
		Map<String, String[]> params = req.raw().getParameterMap();
		
		for (Map.Entry<String, String[]> entry : params.entrySet()) {
			if (entry.getKey().equals(name)) {
				value = entry.getValue()[0];
			}
		}
		
		return value;
	}
	public static String getApplicationPath() {
		return applicationPath;
	}
}
