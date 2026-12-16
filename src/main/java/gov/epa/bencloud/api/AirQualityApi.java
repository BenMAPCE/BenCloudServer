package gov.epa.bencloud.api;

import static gov.epa.bencloud.server.database.jooq.data.Tables.AIR_QUALITY_CELL;
import static gov.epa.bencloud.server.database.jooq.data.Tables.AIR_QUALITY_LAYER;
import static gov.epa.bencloud.server.database.jooq.data.Tables.AIR_QUALITY_LAYER_METRICS;
import static gov.epa.bencloud.server.database.jooq.data.Tables.GRID_DEFINITION;
import static gov.epa.bencloud.server.database.jooq.data.Tables.INCIDENCE_DATASET;
import static gov.epa.bencloud.server.database.jooq.data.Tables.POLLUTANT;
import static gov.epa.bencloud.server.database.jooq.data.Tables.POLLUTANT_METRIC;
import static gov.epa.bencloud.server.database.jooq.data.Tables.SEASONAL_METRIC;
import static gov.epa.bencloud.server.database.jooq.data.Tables.STATISTIC_TYPE;
import static gov.epa.bencloud.server.database.jooq.data.Tables.TASK_BATCH;

import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import javax.servlet.MultipartConfigElement;
import javax.servlet.http.Part;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSON;
import org.jooq.JSONFormat;
import org.jooq.JSONFormat.RecordFormat;
import org.jooq.OrderField;
import org.jooq.Record1;
import org.jooq.Record13;
import org.jooq.Record16;
import org.jooq.Record17;
import org.jooq.Record18;
import org.jooq.Record2;
import org.jooq.Record21;
import org.jooq.Record22;
import org.jooq.Record3;
import org.jooq.Record6;
import org.jooq.Record7;
import org.jooq.Result;
import org.jooq.SortOrder;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.jooq.impl.SQLDataType;
import org.pac4j.core.profile.UserProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.opencsv.CSVReader;

import gov.epa.bencloud.Constants;
import gov.epa.bencloud.api.model.AirQualityCell;
import gov.epa.bencloud.api.model.AirQualityCellMetric;
import gov.epa.bencloud.api.model.ValidationMessage;
import gov.epa.bencloud.api.util.AirQualityUtil;
import gov.epa.bencloud.api.util.UserIdUtil;
import gov.epa.bencloud.api.util.SortUtil;
import gov.epa.bencloud.api.util.ApiUtil;
import gov.epa.bencloud.api.util.FilestoreUtil;
import gov.epa.bencloud.server.database.JooqUtil;
import gov.epa.bencloud.server.database.jooq.data.tables.records.AirQualityLayerRecord;
import gov.epa.bencloud.server.database.jooq.data.tables.records.IncidenceDatasetRecord;
import gov.epa.bencloud.server.database.jooq.data.tables.records.TaskBatchRecord;
import gov.epa.bencloud.server.tasks.TaskQueue;
import gov.epa.bencloud.server.tasks.model.Task;
import gov.epa.bencloud.server.util.DataConversionUtil;
import gov.epa.bencloud.server.util.ParameterUtil;

import spark.Request;
import spark.Response;

/*
 * Methods 
 */
public class AirQualityApi {
	private static final Logger log = LoggerFactory.getLogger(AirQualityApi.class);

	/**
	 * 
	 * @param request
	 * @param response
	 * @param userProfile
	 * @return a JSON array of the air quality group names.
	 */
	public static Object getAirQualityGroupNames(Request request, Response response, Optional<UserProfile> userProfile, String taskUuid) {
		int pollutantId;
    
		try {
			pollutantId = ParameterUtil.getParameterValueAsInteger(request.raw().getParameter("pollutantId"), 0);
		} catch (NumberFormatException e) {
			e.printStackTrace();
			return CoreApi.getErrorResponseInvalidId(request, response);
		} catch (IllegalArgumentException e) {
			e.printStackTrace();
			return CoreApi.getErrorResponseInvalidId(request, response);
		}
		
		String userId = userProfile.get().getId();

		Condition filterCondition = AIR_QUALITY_LAYER.SHARE_SCOPE.eq(Constants.SHARING_ALL).or(AIR_QUALITY_LAYER.USER_ID.eq(userId));

		filterCondition = filterCondition.and(AIR_QUALITY_LAYER.ARCHIVED.eq((short) 0));

		if (pollutantId != 0) {
			filterCondition = filterCondition.and(DSL.field(AIR_QUALITY_LAYER.POLLUTANT_ID).eq(pollutantId));
		}

		DSLContext create = DSL.using(JooqUtil.getJooqConfiguration(taskUuid));

		Result<Record1<String>> aqGroupNames = create.select(
		AIR_QUALITY_LAYER.GROUP_NAME)
		.from(AIR_QUALITY_LAYER)
		.where(filterCondition.and(AIR_QUALITY_LAYER.GROUP_NAME.isNotNull()))
		.groupBy(AIR_QUALITY_LAYER.GROUP_NAME)
		.orderBy(AIR_QUALITY_LAYER.GROUP_NAME)
		.fetch();


		//log.debug("Requested all pollutants: " + userProfile.get().getId());
		response.type("application/json");
		return aqGroupNames.formatJSON(new JSONFormat().header(false).recordFormat(RecordFormat.	OBJECT));

  }

	/**
	 * 
	 * @param request
	 * @param response
	 * @param userProfile
	 * @return a JSON representation of the air quality layer definitions for the given request.
	 */
	public static Object getAirQualityLayerDefinitions(Request request, Response response, Optional<UserProfile> userProfile, String taskUuid) {
		
		int pollutantId;
		int page;
		int rowsPerPage;
		String sortBy;
		boolean descending;
		String filter;
		boolean showAll;
		String groupName;

		try {
			pollutantId = ParameterUtil.getParameterValueAsInteger(request.raw().getParameter("pollutantId"), 0);
			page = ParameterUtil.getParameterValueAsInteger(request.raw().getParameter("page"), 1);
			
			if(ParameterUtil.getParameterValueAsString(request.raw().getParameter("rowsPerPage"), "").equalsIgnoreCase("0")) {
				rowsPerPage = 1000000; //Let's use one million as a reasonable approximation of "all"
			} else {
				rowsPerPage = ParameterUtil.getParameterValueAsInteger(request.raw().getParameter("rowsPerPage"), 10);	
			}
			sortBy = ParameterUtil.getParameterValueAsString(request.raw().getParameter("sortBy"), "");
			descending = ParameterUtil.getParameterValueAsBoolean(request.raw().getParameter("descending"), false);
			filter = ParameterUtil.getParameterValueAsString(request.raw().getParameter("filter"), "");
			showAll = ParameterUtil.getParameterValueAsBoolean(request.raw().getParameter("showAll"), false);
			groupName = ParameterUtil.getParameterValueAsString(request.raw().getParameter("groupName"), "");

		} catch (NumberFormatException e) {
			e.printStackTrace();
			return CoreApi.getErrorResponseInvalidId(request, response);
		} catch (IllegalArgumentException e) {
			e.printStackTrace();
			return CoreApi.getErrorResponseInvalidId(request, response);
		}
		
		String userId = userProfile.get().getId();

//		System.out.println("");
//		System.out.println("page: " + page);
//		System.out.println("pollutantId: " + pollutantId);
//		System.out.println("rowsPerPage: " + rowsPerPage);
//		System.out.println("sortBy: " + sortBy);
//		System.out.println("descending" + descending);
//		System.out.println("filter: " + filter);
		
		List<OrderField<?>> orderFields = new ArrayList<>();
		
		setAirQualityLayersSortOrder(sortBy, descending, orderFields);
		
		//Condition searchCondition = DSL.falseCondition();
		Condition filterCondition = DSL.trueCondition();
		
		Condition pollutantCondition = DSL.trueCondition();

		filterCondition = filterCondition.and(AIR_QUALITY_LAYER.ARCHIVED.eq((short) 0));

		if (pollutantId != 0) {
			pollutantCondition = DSL.field(AIR_QUALITY_LAYER.POLLUTANT_ID).eq(pollutantId);
			filterCondition = filterCondition.and(pollutantCondition);
		}

		if (!"".equals(filter)) {
			filterCondition = filterCondition.and(buildAirQualityLayersFilterCondition(filter));
			// System.out.println(filterCondition);
		}

		if (!"".equals(groupName)) {
			filterCondition = filterCondition.and(DSL.field(AIR_QUALITY_LAYER.GROUP_NAME).equalIgnoreCase(groupName));
		}

		// Skip the following for an admin user that wants to see all data
		if(!showAll || !CoreApi.isAdmin(userProfile)) {
			filterCondition = filterCondition.and(AIR_QUALITY_LAYER.SHARE_SCOPE.eq(Constants.SHARING_ALL).or(AIR_QUALITY_LAYER.USER_ID.eq(userId)));
		}

		// This is a temporary restriction to enable version 1.1.0 to operate correctly
		// The original AQ surfaces were removed and replaced by new ones with this release
		// But, the missing surfaces were preventing analysis results from being viewed.
		// We put them back with patch 94 and added the following line to supress them from display.
		filterCondition = filterCondition.and(DSL.field(AIR_QUALITY_LAYER.ID.notIn(6,16,19,21,23,36)));

		Integer filteredRecordsCount = 
				DSL.using(JooqUtil.getJooqConfiguration()).select(DSL.count())
				.from(AIR_QUALITY_LAYER)
				.join(POLLUTANT).on(POLLUTANT.ID.eq(AIR_QUALITY_LAYER.POLLUTANT_ID))				
				.join(GRID_DEFINITION).on(GRID_DEFINITION.ID.eq(AIR_QUALITY_LAYER.GRID_DEFINITION_ID))	
				.where(filterCondition)
				.fetchOne(DSL.count());
		
		//System.out.println("filteredRecordsCount: " + filteredRecordsCount);
	
		DSLContext create = DSL.using(JooqUtil.getJooqConfiguration(taskUuid));
		Table<Record13<Integer, Integer, String, Integer, String, Integer, String, Integer, Double, Double, Double, Double, Double>> metricStatistics = create.select(
				AIR_QUALITY_LAYER_METRICS.AIR_QUALITY_LAYER_ID,
				AIR_QUALITY_LAYER_METRICS.METRIC_ID,
				POLLUTANT_METRIC.NAME.as("metric_name"),
				AIR_QUALITY_LAYER_METRICS.SEASONAL_METRIC_ID,
				SEASONAL_METRIC.NAME.as("seasonal_metric_name"),
				AIR_QUALITY_LAYER_METRICS.ANNUAL_STATISTIC_ID,
				STATISTIC_TYPE.NAME.as("annual_statistic_name"),
				AIR_QUALITY_LAYER_METRICS.CELL_COUNT,
				AIR_QUALITY_LAYER_METRICS.MIN_VALUE,
				AIR_QUALITY_LAYER_METRICS.MAX_VALUE,
				AIR_QUALITY_LAYER_METRICS.MEAN_VALUE,
				AIR_QUALITY_LAYER_METRICS.PCT_2_5,
				AIR_QUALITY_LAYER_METRICS.PCT_97_5)
				.from(AIR_QUALITY_LAYER_METRICS)
				.join(POLLUTANT_METRIC).on(POLLUTANT_METRIC.ID.eq(AIR_QUALITY_LAYER_METRICS.METRIC_ID))
				.join(SEASONAL_METRIC).on(SEASONAL_METRIC.ID.eq(AIR_QUALITY_LAYER_METRICS.SEASONAL_METRIC_ID))
				.join(STATISTIC_TYPE).on(STATISTIC_TYPE.ID.eq(AIR_QUALITY_LAYER_METRICS.ANNUAL_STATISTIC_ID))
				.asTable("metric_statistics");

		@SuppressWarnings("unchecked")
		@NotNull Result<Record17<Integer, String, String, String, Short, Integer, Integer, String, String, String, String, String, String, String, String, LocalDateTime, JSON>> aqRecords = 
			create.select(
						AIR_QUALITY_LAYER.ID, 
						AIR_QUALITY_LAYER.NAME,
						DSL.coalesce(AIR_QUALITY_LAYER.GROUP_NAME, "").as("group_name"),
						AIR_QUALITY_LAYER.USER_ID,
						AIR_QUALITY_LAYER.SHARE_SCOPE,
						AIR_QUALITY_LAYER.GRID_DEFINITION_ID,
						AIR_QUALITY_LAYER.POLLUTANT_ID,
						POLLUTANT.NAME.as("pollutant_name"), 
						POLLUTANT.FRIENDLY_NAME.as("pollutant_friendly_name"),
						GRID_DEFINITION.NAME.as("grid_definition_name"),
						AIR_QUALITY_LAYER.AQ_YEAR,
						AIR_QUALITY_LAYER.DESCRIPTION,
						AIR_QUALITY_LAYER.SOURCE,
						AIR_QUALITY_LAYER.DATA_TYPE,
						AIR_QUALITY_LAYER.FILENAME,
						AIR_QUALITY_LAYER.UPLOAD_DATE,
						DSL.jsonArrayAgg(DSL.jsonbObject(
								metricStatistics.field("metric_id"),
								metricStatistics.field("metric_name"),
								metricStatistics.field("seasonal_metric_id"),
								metricStatistics.field("seasonal_metric_name"),
								metricStatistics.field("annual_statistic_id"),
								metricStatistics.field("annual_statistic_name"),
								metricStatistics.field("cell_count"),
								metricStatistics.field("min_value"),
								metricStatistics.field("max_value"),
								metricStatistics.field("mean_value"),
								metricStatistics.field("pct_2_5"),
								metricStatistics.field("pct_97_5")
								)).as("metric_statistics")
						)
				.from(AIR_QUALITY_LAYER)
				.leftJoin(metricStatistics).on(((Field<Integer>)metricStatistics.field("air_quality_layer_id")).eq(AIR_QUALITY_LAYER.ID))
				.join(POLLUTANT).on(POLLUTANT.ID.eq(AIR_QUALITY_LAYER.POLLUTANT_ID))				
				.join(GRID_DEFINITION).on(GRID_DEFINITION.ID.eq(AIR_QUALITY_LAYER.GRID_DEFINITION_ID))
				.where(filterCondition)
				.groupBy(AIR_QUALITY_LAYER.ID, 
						AIR_QUALITY_LAYER.NAME,
						AIR_QUALITY_LAYER.GROUP_NAME,
						AIR_QUALITY_LAYER.USER_ID,
						AIR_QUALITY_LAYER.SHARE_SCOPE,
						AIR_QUALITY_LAYER.GRID_DEFINITION_ID,
						AIR_QUALITY_LAYER.POLLUTANT_ID,
						POLLUTANT.NAME, 
						POLLUTANT.FRIENDLY_NAME,
						GRID_DEFINITION.NAME,
						AIR_QUALITY_LAYER.AQ_YEAR,
						AIR_QUALITY_LAYER.DESCRIPTION,
						AIR_QUALITY_LAYER.SOURCE,
						AIR_QUALITY_LAYER.DATA_TYPE,
						AIR_QUALITY_LAYER.FILENAME,
						AIR_QUALITY_LAYER.UPLOAD_DATE)
				.orderBy(orderFields)
				.offset((page * rowsPerPage) - rowsPerPage)
				.limit(rowsPerPage)
				.fetch();
	
		
		//System.out.println("aqRecords: " + aqRecords.size());

		UserIdUtil.mask(aqRecords, AIR_QUALITY_LAYER.USER_ID, UserIdUtil.Viewer.of(userProfile));

		ObjectMapper mapper = new ObjectMapper();
		ObjectNode data = mapper.createObjectNode();
		
		data.put("filteredRecordsCount", filteredRecordsCount);

		try {
			JsonFactory factory = mapper.getFactory();
			JsonParser jp = factory.createParser(
					aqRecords.formatJSON(new JSONFormat().header(false).recordFormat(RecordFormat.OBJECT)));
			JsonNode actualObj = mapper.readTree(jp);
			data.set("records", actualObj);
		} catch (JsonParseException e) {
			log.error("Error parsing JSON",e);
		} catch (JsonProcessingException e) {
			log.error("Error processing JSON",e);
		} catch (IOException e) {
			log.error("IO Exception", e);
		}
		
		//System.out.println(data);
		//System.out.println(aqRecords.formatJSON(new JSONFormat().header(false).recordFormat(RecordFormat.OBJECT)));
		
		response.type("application/json");
		return data;
	}
	
	/**
	 * 
	 * @param request
	 * @param response
	 * @param userProfile
	 * @return a JSON representation of the air quality layer definitions by metric for the given request.
	 */
	public static Object getAirQualityLayerDefinitionsByMetric(Request request, Response response, Optional<UserProfile> userProfile, String taskUuid) {
		
		String userId = userProfile.get().getId();		
		int pollutantId;
		int page;
		int rowsPerPage;
		String sortBy;
		boolean descending;
		String filter;
		boolean showAll;
		try {
			pollutantId = ParameterUtil.getParameterValueAsInteger(request.raw().getParameter("pollutantId"), 0);
			page = ParameterUtil.getParameterValueAsInteger(request.raw().getParameter("page"), 1);
			rowsPerPage = ParameterUtil.getParameterValueAsInteger(request.raw().getParameter("rowsPerPage"), 10);
			sortBy = ParameterUtil.getParameterValueAsString(request.raw().getParameter("sortBy"), "");
			descending = ParameterUtil.getParameterValueAsBoolean(request.raw().getParameter("descending"), false);
			filter = ParameterUtil.getParameterValueAsString(request.raw().getParameter("filter"), "");
			showAll = ParameterUtil.getParameterValueAsBoolean(request.raw().getParameter("showAll"), false);
		} catch (NumberFormatException e) {
			e.printStackTrace();
			return CoreApi.getErrorResponseInvalidId(request, response);
		} catch (IllegalArgumentException e) {
			e.printStackTrace();
			return CoreApi.getErrorResponseInvalidId(request, response);
		}
		
//		System.out.println("");
//		System.out.println("page: " + page);
//		System.out.println("pollutantId: " + pollutantId);
//		System.out.println("rowsPerPage: " + rowsPerPage);
//		System.out.println("sortBy: " + sortBy);
//		System.out.println("descending" + descending);
//		System.out.println("filter: " + filter);
		
		List<OrderField<?>> orderFields = new ArrayList<>();
		
		setAirQualityLayersSortOrder(sortBy, descending, orderFields);
		
		//Condition searchCondition = DSL.falseCondition();
		Condition filterCondition = DSL.trueCondition();
		
		Condition pollutantCondition = DSL.trueCondition();

		filterCondition = filterCondition.and(AIR_QUALITY_LAYER.ARCHIVED.eq((short) 0));

		if (pollutantId != 0) {
			pollutantCondition = DSL.field(AIR_QUALITY_LAYER.POLLUTANT_ID).eq(pollutantId);
			filterCondition = filterCondition.and(pollutantCondition);
		}
		
		if (!"".equals(filter)) {
			filterCondition = filterCondition.and(buildAirQualityLayersFilterCondition(filter));

			// System.out.println(filterCondition);
		}
		// Skip the following for an admin user that wants to see all data
		if(!showAll || !CoreApi.isAdmin(userProfile)) {
			filterCondition = filterCondition.and(AIR_QUALITY_LAYER.SHARE_SCOPE.eq(Constants.SHARING_ALL).or(AIR_QUALITY_LAYER.USER_ID.eq(userId)));
		}
		//System.out.println(orderFields);
	

		Integer filteredRecordsCount = 
				DSL.using(JooqUtil.getJooqConfiguration()).select(DSL.count())
				.from(AIR_QUALITY_LAYER)
				.join(AIR_QUALITY_LAYER_METRICS).on(AIR_QUALITY_LAYER_METRICS.AIR_QUALITY_LAYER_ID.eq(AIR_QUALITY_LAYER.ID))
				.join(POLLUTANT).on(POLLUTANT.ID.eq(AIR_QUALITY_LAYER.POLLUTANT_ID))				
				.join(GRID_DEFINITION).on(GRID_DEFINITION.ID.eq(AIR_QUALITY_LAYER.GRID_DEFINITION_ID))
				
				.where(filterCondition)
				.fetchOne(DSL.count());
		
		//System.out.println("filteredRecordsCount: " + filteredRecordsCount);
		DSLContext create = DSL.using(JooqUtil.getJooqConfiguration(taskUuid));
		Result<Record21<Integer, String, Integer, String, Integer, String, Integer, String, Integer, Double, Double, Double, Double, Double, String, Short, Integer, String, Integer, String, String>> aqRecords = 
			create.select(
						AIR_QUALITY_LAYER.ID, 
						AIR_QUALITY_LAYER.NAME,
						AIR_QUALITY_LAYER_METRICS.METRIC_ID,
						POLLUTANT_METRIC.NAME.as("metric"),
						AIR_QUALITY_LAYER_METRICS.SEASONAL_METRIC_ID,
						SEASONAL_METRIC.NAME.as("seasonal_metric"),
						AIR_QUALITY_LAYER_METRICS.ANNUAL_STATISTIC_ID,
						STATISTIC_TYPE.NAME.as("statistic"),
						AIR_QUALITY_LAYER_METRICS.CELL_COUNT,
						AIR_QUALITY_LAYER_METRICS.MIN_VALUE,
						AIR_QUALITY_LAYER_METRICS.MAX_VALUE,
						AIR_QUALITY_LAYER_METRICS.MEAN_VALUE,
						AIR_QUALITY_LAYER_METRICS.PCT_2_5,
						AIR_QUALITY_LAYER_METRICS.PCT_97_5,
						AIR_QUALITY_LAYER.USER_ID,
						AIR_QUALITY_LAYER.SHARE_SCOPE,
						AIR_QUALITY_LAYER.GRID_DEFINITION_ID,
						GRID_DEFINITION.NAME.as("grid_definition_name"),
						AIR_QUALITY_LAYER.POLLUTANT_ID,
						POLLUTANT.NAME.as("pollutant_name"),
						POLLUTANT.FRIENDLY_NAME.as("pollutant_friendly_name")
						)
				.from(AIR_QUALITY_LAYER)
				.join(AIR_QUALITY_LAYER_METRICS).on(AIR_QUALITY_LAYER_METRICS.AIR_QUALITY_LAYER_ID.eq(AIR_QUALITY_LAYER.ID))
				.join(POLLUTANT).on(POLLUTANT.ID.eq(AIR_QUALITY_LAYER.POLLUTANT_ID))				
				.join(GRID_DEFINITION).on(GRID_DEFINITION.ID.eq(AIR_QUALITY_LAYER.GRID_DEFINITION_ID))
				.join(POLLUTANT_METRIC).on(POLLUTANT_METRIC.ID.eq(AIR_QUALITY_LAYER_METRICS.METRIC_ID))
				.join(SEASONAL_METRIC).on(SEASONAL_METRIC.ID.eq(AIR_QUALITY_LAYER_METRICS.SEASONAL_METRIC_ID))
				.join(STATISTIC_TYPE).on(STATISTIC_TYPE.ID.eq(AIR_QUALITY_LAYER_METRICS.ANNUAL_STATISTIC_ID))
				.where(filterCondition)
				.orderBy(orderFields)
				.offset((page * rowsPerPage) - rowsPerPage)
				.limit(rowsPerPage)
				.fetch();
		
		//System.out.println("aqRecords: " + aqRecords.size());

		UserIdUtil.mask(aqRecords, AIR_QUALITY_LAYER.USER_ID, UserIdUtil.Viewer.of(userProfile));

		ObjectMapper mapper = new ObjectMapper();
		ObjectNode data = mapper.createObjectNode();
		
		data.put("filteredRecordsCount", filteredRecordsCount);

		try {
			JsonFactory factory = mapper.getFactory();
			JsonParser jp = factory.createParser(
					aqRecords.formatJSON(new JSONFormat().header(false).recordFormat(RecordFormat.OBJECT)));
			JsonNode actualObj = mapper.readTree(jp);
			data.set("records", actualObj);
		} catch (JsonParseException e) {
			log.error("Error parsing JSON",e);
		} catch (JsonProcessingException e) {
			log.error("Error processing JSON",e);
		} catch (IOException e) {
			log.error("IO Exception", e);
		}
		
		//System.out.println(data);
		//System.out.println(aqRecords.formatJSON(new JSONFormat().header(false).recordFormat(RecordFormat.OBJECT)));
		
		response.type("application/json");
		return data;
	}
		
	
	/**
	 * @param request - expected to contain id param
	 * @param response
	 * @param optional
	 * @return Single air quality layer definition as json string 
	 */
	public static Object getAirQualityLayerDefinition(Request request, Response response, Optional<UserProfile> userProfile) {
		
		Integer id;
		try {
			id = Integer.valueOf(request.params("id"));
		} catch (NumberFormatException e) {
			e.printStackTrace();
			return CoreApi.getErrorResponseInvalidId(request, response);
		}
		
		Record16<Integer, String, String, Short, Integer, Integer, String, String, String, String, String, LocalDateTime, String, String, String, JSON> aqRecord = getAirQualityLayerDefinition(id, userProfile);
		response.type("application/json");
		if(aqRecord == null) {
			return CoreApi.getErrorResponseNotFound(request, response);
		} else {
			return aqRecord.formatJSON(new JSONFormat().header(false).recordFormat(RecordFormat.OBJECT));
		}
	}
	
	
	/**
	 * 
	 * @param id
	 * @param userProfile
	 * @return a representation of an air quality layer definition.
	 */
	@SuppressWarnings("unchecked")
	public static @Nullable Record16<Integer, String, String, Short, Integer, Integer, String, String, String, String, String, LocalDateTime, String, String, String, JSON> getAirQualityLayerDefinition(Integer id, Optional<UserProfile> userProfile) {
		String userId = userProfile.get().getId();
		DSLContext create = DSL.using(JooqUtil.getJooqConfiguration());
		
		Table<Record13<Integer, Integer, String, Integer, String, Integer, String, Integer, Double, Double, Double, Double, Double>> metricStatistics = create.select(
				AIR_QUALITY_LAYER_METRICS.AIR_QUALITY_LAYER_ID,
				AIR_QUALITY_LAYER_METRICS.METRIC_ID,
				POLLUTANT_METRIC.NAME.as("metric_name"),
				AIR_QUALITY_LAYER_METRICS.SEASONAL_METRIC_ID,
				SEASONAL_METRIC.NAME.as("seasonal_metric_name"),
				AIR_QUALITY_LAYER_METRICS.ANNUAL_STATISTIC_ID,
				STATISTIC_TYPE.NAME.as("annual_statistic_name"),
				AIR_QUALITY_LAYER_METRICS.CELL_COUNT,
				AIR_QUALITY_LAYER_METRICS.MIN_VALUE,
				AIR_QUALITY_LAYER_METRICS.MAX_VALUE,
				AIR_QUALITY_LAYER_METRICS.MEAN_VALUE,
				AIR_QUALITY_LAYER_METRICS.PCT_2_5,
				AIR_QUALITY_LAYER_METRICS.PCT_97_5)
				.from(AIR_QUALITY_LAYER_METRICS)
				.join(POLLUTANT_METRIC).on(POLLUTANT_METRIC.ID.eq(AIR_QUALITY_LAYER_METRICS.METRIC_ID))
				.leftJoin(SEASONAL_METRIC).on(SEASONAL_METRIC.ID.eq(AIR_QUALITY_LAYER_METRICS.SEASONAL_METRIC_ID))
				.leftJoin(STATISTIC_TYPE).on(STATISTIC_TYPE.ID.eq(AIR_QUALITY_LAYER_METRICS.ANNUAL_STATISTIC_ID))
				.asTable("metric_statistics");
		

		return create.select(
				AIR_QUALITY_LAYER.ID, 
				AIR_QUALITY_LAYER.NAME,
				AIR_QUALITY_LAYER.USER_ID,
				AIR_QUALITY_LAYER.SHARE_SCOPE,
				AIR_QUALITY_LAYER.GRID_DEFINITION_ID,
				AIR_QUALITY_LAYER.POLLUTANT_ID,
				AIR_QUALITY_LAYER.AQ_YEAR,
				AIR_QUALITY_LAYER.DESCRIPTION,
				AIR_QUALITY_LAYER.SOURCE,
				AIR_QUALITY_LAYER.DATA_TYPE,
				AIR_QUALITY_LAYER.FILENAME,
				AIR_QUALITY_LAYER.UPLOAD_DATE,
				POLLUTANT.NAME.as("pollutant_name"), 
				POLLUTANT.FRIENDLY_NAME.as("pollutant_friendly_name"),
				GRID_DEFINITION.NAME.as("grid_definition_name"),
				DSL.jsonArrayAgg(DSL.jsonbObject(
						metricStatistics.field("metric_id"),
						metricStatistics.field("metric_name"),
						metricStatistics.field("seasonal_metric_id"),
						metricStatistics.field("seasonal_metric_name"),
						metricStatistics.field("annual_statistic_id"),
						metricStatistics.field("annual_statistic_name"),
						metricStatistics.field("cell_count"),
						metricStatistics.field("min_value"),
						metricStatistics.field("max_value"),
						metricStatistics.field("mean_value"),
						metricStatistics.field("pct_2_5"),
						metricStatistics.field("pct_97_5")
						)).as("metric_statistics")
				)
		.from(AIR_QUALITY_LAYER)
		.join(metricStatistics).on(((Field<Integer>)metricStatistics.field("air_quality_layer_id")).eq(AIR_QUALITY_LAYER.ID))
		.join(POLLUTANT).on(POLLUTANT.ID.eq(AIR_QUALITY_LAYER.POLLUTANT_ID))				
		.join(GRID_DEFINITION).on(GRID_DEFINITION.ID.eq(AIR_QUALITY_LAYER.GRID_DEFINITION_ID))
		.where(AIR_QUALITY_LAYER.ID.eq(id))
		.and(AIR_QUALITY_LAYER.SHARE_SCOPE.eq(Constants.SHARING_ALL).or(AIR_QUALITY_LAYER.USER_ID.eq(userId)).or(CoreApi.isAdmin(userProfile) ? DSL.trueCondition() : DSL.falseCondition()))
		.groupBy(AIR_QUALITY_LAYER.ID
				, AIR_QUALITY_LAYER.NAME
				, AIR_QUALITY_LAYER.USER_ID
				, AIR_QUALITY_LAYER.SHARE_SCOPE
				, AIR_QUALITY_LAYER.GRID_DEFINITION_ID
				, AIR_QUALITY_LAYER.POLLUTANT_ID
				, AIR_QUALITY_LAYER.AQ_YEAR
				, AIR_QUALITY_LAYER.DESCRIPTION
				, AIR_QUALITY_LAYER.SOURCE
				, AIR_QUALITY_LAYER.DATA_TYPE
				, AIR_QUALITY_LAYER.FILENAME
				, AIR_QUALITY_LAYER.UPLOAD_DATE				
				, POLLUTANT.NAME
				, POLLUTANT.FRIENDLY_NAME
				, GRID_DEFINITION.NAME
				
				)
		.fetchOne();
	}

	/**
	 * 
	 * @param id
	 * @return an air quality layer grid definition id for the given air quality layer id.
	 */
	public static Integer getAirQualityLayerGridId(Integer id) {
		return DSL.using(JooqUtil.getJooqConfiguration())
		.select(
				AIR_QUALITY_LAYER.GRID_DEFINITION_ID)
		.from(AIR_QUALITY_LAYER)
		.where(AIR_QUALITY_LAYER.ID.eq(id))
		.fetchOne().value1();
	}
	
	public static String getAirQualityLayerName(Integer id) {
		return DSL.using(JooqUtil.getJooqConfiguration())
		.select(
				AIR_QUALITY_LAYER.NAME)
		.from(AIR_QUALITY_LAYER)
		.where(AIR_QUALITY_LAYER.ID.eq(id))
		.fetchOne().value1();	
	}
	
	/**
	 * 
	 * @param request
	 * @param response
	 * @param userProfile
	 * @return a JSON representation of the air quality layer details for a given air quality layer (aq layer id is a request parameter).
	 */
	public static Object getAirQualityLayerDetails(Request request, Response response, Optional<UserProfile> userProfile) {
		
		String userId = userProfile.get().getId();
		//System.out.println("in getAirQualityLayerDetails");
		
		int id;
		int page;
		int rowsPerPage;
		String sortBy;
		boolean descending;
		String filter;
		try {
			id = Integer.valueOf(request.params("id"));
			page = ParameterUtil.getParameterValueAsInteger(request.raw().getParameter("page"), 1);
			rowsPerPage = ParameterUtil.getParameterValueAsInteger(request.raw().getParameter("rowsPerPage"), 10);
			sortBy = ParameterUtil.getParameterValueAsString(request.raw().getParameter("sortBy"), "");
			descending = ParameterUtil.getParameterValueAsBoolean(request.raw().getParameter("descending"), false);
			filter = ParameterUtil.getParameterValueAsString(request.raw().getParameter("filter"), "");
		} catch (NumberFormatException e) {
			e.printStackTrace();
			return CoreApi.getErrorResponseInvalidId(request, response);
		} catch (IllegalArgumentException e) {
			e.printStackTrace();
			return CoreApi.getErrorResponseInvalidId(request, response);
		}
		//System.out.println("id: " + id);
		//System.out.println("filter: " + filter);
		//System.out.println("rowsPerPage: " + rowsPerPage);

		Condition filterCondition = DSL.trueCondition();
		Condition airQualityLayerCondition = DSL.trueCondition();
		
		if (id != 0) {
			airQualityLayerCondition = DSL.field(AIR_QUALITY_CELL.AIR_QUALITY_LAYER_ID).eq(id);
			filterCondition = filterCondition.and(airQualityLayerCondition);
		}

		if (!"".equals(filter)) {
			filterCondition = filterCondition.and(buildAirQualityCellsFilterCondition(filter));
		}
		filterCondition = filterCondition.and(AIR_QUALITY_LAYER.SHARE_SCOPE.eq(Constants.SHARING_ALL).or(AIR_QUALITY_LAYER.USER_ID.eq(userId)).or(CoreApi.isAdmin(userProfile) ? DSL.trueCondition() : DSL.falseCondition()));
	
		List<OrderField<?>> orderFields = new ArrayList<>();
		
		//System.out.println("sortBy: " + sortBy);
		
		setAirQualityCellsSortOrder(sortBy, descending, orderFields);


		Integer filteredRecordsCount = 
				DSL.using(JooqUtil.getJooqConfiguration()).select(DSL.count())
				.from(AIR_QUALITY_CELL)
				.join(AIR_QUALITY_LAYER).on(AIR_QUALITY_CELL.AIR_QUALITY_LAYER_ID.eq(AIR_QUALITY_LAYER.ID))
				.leftJoin(POLLUTANT_METRIC).on(AIR_QUALITY_CELL.METRIC_ID.eq(POLLUTANT_METRIC.ID))
				.leftJoin(SEASONAL_METRIC).on(AIR_QUALITY_CELL.SEASONAL_METRIC_ID.eq(SEASONAL_METRIC.ID))
				.where(filterCondition)
				.fetchOne(DSL.count());

		//System.out.println("filteredRecordsCount: " + filteredRecordsCount);
		Result<Record6<Integer, Integer, String, String, String, Double>> aqRecords;
		
		if(request.headers("Accept").equalsIgnoreCase("text/csv")) {			
			//for export (csv)
			aqRecords = DSL.using(JooqUtil.getJooqConfiguration())
					.select(
							AIR_QUALITY_CELL.GRID_COL.as("Column"),
							AIR_QUALITY_CELL.GRID_ROW.as("Row"),
							POLLUTANT_METRIC.NAME.as("Metric"),
							SEASONAL_METRIC.NAME.as("Seasonal Metric"),
							STATISTIC_TYPE.NAME.as("Annual Metric"),
							AIR_QUALITY_CELL.VALUE.as("Value")
							)
					.from(AIR_QUALITY_CELL)
					.join(AIR_QUALITY_LAYER).on(AIR_QUALITY_CELL.AIR_QUALITY_LAYER_ID.eq(AIR_QUALITY_LAYER.ID))
					.leftJoin(POLLUTANT_METRIC).on(AIR_QUALITY_CELL.METRIC_ID.eq(POLLUTANT_METRIC.ID))
					.leftJoin(SEASONAL_METRIC).on(AIR_QUALITY_CELL.SEASONAL_METRIC_ID.eq(SEASONAL_METRIC.ID))
					.leftJoin(STATISTIC_TYPE).on(AIR_QUALITY_CELL.ANNUAL_STATISTIC_ID.eq(STATISTIC_TYPE.ID))
					.where(filterCondition)
					.orderBy(orderFields)
					.offset((page * rowsPerPage) - rowsPerPage)
					.limit(rowsPerPage)
					.fetch();
			
			Record1<String> layerInfo = DSL.using(JooqUtil.getJooqConfiguration())
					.select(AIR_QUALITY_LAYER.NAME)
					.from(AIR_QUALITY_LAYER)
					.where(AIR_QUALITY_LAYER.ID.eq(id))
					.fetchOne();
			String fileName = createFilename(layerInfo.get(AIR_QUALITY_LAYER.NAME));
			response.type("text/csv");
			response.header("Content-Disposition", "attachment; filename="+ fileName);
			response.header("Access-Control-Expose-Headers", "Content-Disposition");
						
			return aqRecords.formatCSV();
		}
		else {
			//for table (json)
			aqRecords = DSL.using(JooqUtil.getJooqConfiguration())
					.select(
							AIR_QUALITY_CELL.GRID_COL,
							AIR_QUALITY_CELL.GRID_ROW,
							POLLUTANT_METRIC.NAME.as("metric"),
							SEASONAL_METRIC.NAME.as("seasonal_metric"),
							STATISTIC_TYPE.NAME.as("annual_statistic"),
							AIR_QUALITY_CELL.VALUE
							)
					.from(AIR_QUALITY_CELL)
					.join(AIR_QUALITY_LAYER).on(AIR_QUALITY_CELL.AIR_QUALITY_LAYER_ID.eq(AIR_QUALITY_LAYER.ID))
					.leftJoin(POLLUTANT_METRIC).on(AIR_QUALITY_CELL.METRIC_ID.eq(POLLUTANT_METRIC.ID))
					.leftJoin(SEASONAL_METRIC).on(AIR_QUALITY_CELL.SEASONAL_METRIC_ID.eq(SEASONAL_METRIC.ID))
					.leftJoin(STATISTIC_TYPE).on(AIR_QUALITY_CELL.ANNUAL_STATISTIC_ID.eq(STATISTIC_TYPE.ID))
					.where(filterCondition)
					.orderBy(orderFields)
					.offset((page * rowsPerPage) - rowsPerPage)
					.limit(rowsPerPage)
					.fetch();
			ObjectMapper mapper = new ObjectMapper();
			ObjectNode data = mapper.createObjectNode();
			
			data.put("filteredRecordsCount", filteredRecordsCount);

			try {
				JsonFactory factory = mapper.getFactory();
				JsonParser jp = factory.createParser(
						aqRecords.formatJSON(new JSONFormat().header(false).recordFormat(RecordFormat.OBJECT)));
				JsonNode actualObj = mapper.readTree(jp);
				data.set("records", actualObj);
			} catch (JsonParseException e) {
				log.error("Error parsing JSON",e);
			} catch (JsonProcessingException e) {
				log.error("Error processing JSON",e);
			} catch (IOException e) {
				log.error("IO Exception", e);
			}

			response.type("application/json");
			return data;
		}		
	}

	/**
	 * 
	 * @param layerName
	 * @return a csv file name for a given layer name.
	 */
	public static String createFilename(String layerName) {
		// Currently allowing periods so we don't break extensions. Need to improve this.
		return layerName.replaceAll("[^A-Za-z0-9._-]+", "") + ".csv";
	}

	/**
	 * 
	 * @param id air quality layer id
	 * @return Map<gridCellId, <metricId + seasonalMetricId + annualMetric, value>>
	 */
	public static Map<Long, AirQualityCell> getAirQualityLayerMap(Integer id, String taskUuid) {
		return getAirQualityLayerMap(id, null, taskUuid);
	}

	/**
	 * 
	 * @param id air quality layer id
	 * @return Map<gridCellId, <metricId + seasonalMetricId + annualMetric, value>>
	 */
	public static Map<Long, AirQualityCell> getAirQualityLayerMap(Integer id, Integer limitToGridId, String taskUuid) {
		// Retrieve the full list of AQ cells in this surface
		Result<Record7<Long, Integer, Integer, Integer, Integer, Integer, Double>> aqRecords = DSL.using(JooqUtil.getJooqConfiguration(taskUuid))
				.select(AIR_QUALITY_CELL.GRID_CELL_ID
						, AIR_QUALITY_CELL.GRID_COL
						, AIR_QUALITY_CELL.GRID_ROW
						, AIR_QUALITY_CELL.METRIC_ID
						, AIR_QUALITY_CELL.SEASONAL_METRIC_ID
						, AIR_QUALITY_CELL.ANNUAL_STATISTIC_ID
						, AIR_QUALITY_CELL.VALUE)
				.from(AIR_QUALITY_CELL)
				.where(AIR_QUALITY_CELL.AIR_QUALITY_LAYER_ID.eq(id))
				.fetch();
		
		//If limitToGrid was provided, filter the results to only those cells that intersect
		String aqGridTable = null;
		String limitGridTable = null;

		Result<Record2<Integer, Integer>> limitedAqCells = null;
		Set<Long> limitCellIds = null;

		if(limitToGridId != null && limitToGridId != 0) {
			// Get the table names for the AQ and limit grids
			Integer aqGridId = AirQualityApi.getAirQualityLayerGridId(id);
			aqGridTable = GridDefinitionApi.getGridDefinitionTableName(aqGridId);
			limitGridTable = GridDefinitionApi.getGridDefinitionTableName(limitToGridId);

			// Get to aq cells that intersect the limit cells
			
			// limitedAqCells = DSL.using(JooqUtil.getJooqConfiguration(taskUuid))
			// 	.select(DSL.field(aqGridTable + ".col", Integer.class), DSL.field(aqGridTable + ".row", Integer.class))
			// 	.from(aqGridTable)
			// 	.join(limitGridTable).on("ST_Intersects(" + aqGridTable + ".geom, ST_Transform(" + limitGridTable + ".geom, ST_SRID(" + aqGridTable + ".geom)))")
			// 	.fetch();

			limitedAqCells = DSL.using(JooqUtil.getJooqConfiguration(taskUuid))
			.with("mask").as(
				DSL.select(DSL.field("ST_Union(ST_Transform(geom, a.srid))").as("geom"))
					.from(limitGridTable)
					.crossJoin(
						DSL.selectDistinct(DSL.field("ST_SRID(geom)", Integer.class).as("srid"))
							.from(aqGridTable)
							.asTable("a")
					)
			)
			.select(
				DSL.field("b.col", Integer.class),
				DSL.field("b.row", Integer.class)
			)
			.from(DSL.table(aqGridTable).as("b"),
					DSL.table("mask").as("m"))
			.where(DSL.condition("ST_Intersects(b.geom, m.geom)"))
			.fetch();
			
			limitCellIds = new HashSet<>();
			// Finally, build a Set of aq cells we should consider in the analysis
			for (Record2<Integer, Integer> r : limitedAqCells) {
				limitCellIds.add(ApiUtil.getCellId(r.value1(), r.value2()));
			}
		}

		Map<Long, AirQualityCell> aqMap = new HashMap<Long, AirQualityCell>();
		
		for(Record7<Long, Integer, Integer, Integer, Integer, Integer, Double> r : aqRecords) {
			//Do we have a top-level entry in aqMap for this cell?
			// If not, add it
			Long cellId = r.get(AIR_QUALITY_CELL.GRID_CELL_ID);

			//Get the cellAqMetrics from the map (or add it to the map)
			// Filter aqRecords to only intersecting cells (if applicable)
			AirQualityCell cellAq = aqMap.get(cellId);
			if (cellAq == null && (limitCellIds == null || limitCellIds.contains(cellId))) {
				cellAq = new AirQualityCell(r.get(AIR_QUALITY_CELL.GRID_COL), r.get(AIR_QUALITY_CELL.GRID_ROW));
				aqMap.put(cellId, cellAq);
			}
			
			// cell = <cell id, (col, row, aqvalues)>
			//   aqvalues = <metricId, <seasonalMetricId, aqValue>
			//      aqValue = annnual statistic, value
			// id=0 for metric or seasonal metric means empty
			// 
			
			//Each cellAq object contains the cell's col, row, and a map of aq values indexed by metric id and seasonal metric id
			if(cellAq != null) {
				Map<Integer, Map<Integer, AirQualityCellMetric>> cellAqMetrics = cellAq.getCellMetrics();
				
				AirQualityCellMetric cellAqMetric = new AirQualityCellMetric(r.get(AIR_QUALITY_CELL.METRIC_ID),r.get(AIR_QUALITY_CELL.SEASONAL_METRIC_ID), r.get(AIR_QUALITY_CELL.ANNUAL_STATISTIC_ID), r.get(AIR_QUALITY_CELL.VALUE));
				
				Map<Integer, AirQualityCellMetric> cellAqSeasonalMetrics = cellAqMetrics.get(r.get(AIR_QUALITY_CELL.METRIC_ID));
				if(cellAqSeasonalMetrics == null) {
					cellAqSeasonalMetrics = new HashMap<Integer, AirQualityCellMetric>();	
					cellAqMetrics.put(r.get(AIR_QUALITY_CELL.METRIC_ID), cellAqSeasonalMetrics);
				}	
						
				if(r.get(AIR_QUALITY_CELL.SEASONAL_METRIC_ID) != null && r.get(AIR_QUALITY_CELL.SEASONAL_METRIC_ID) != 0) {
					cellAqSeasonalMetrics.put(r.get(AIR_QUALITY_CELL.SEASONAL_METRIC_ID), cellAqMetric);				
				} else {
					cellAqSeasonalMetrics.put(0, cellAqMetric);
				}
			}
		}
		
		return aqMap;
	}
	
	/*
	 * 
	 */
	public static Object postAirQualityLayer(Request request, Response response, Optional<UserProfile> userProfile) {
		request.attribute("org.eclipse.jetty.multipartConfig", new MultipartConfigElement("/temp"));
		String groupName = ""; 
		String userLayerName= ""; //layer name entered by users
		Integer pollutantId;
		Integer gridId;
		String aqYear; //We currently limit one year value per batch import.
		String description;
		String source;
		String dataType;		
		Map<String, Integer> csvFilestoreIds = null; //layerName and filestoreId
		csvFilestoreIds = new HashMap<String, Integer>();
		
		try{
			pollutantId = ApiUtil.getMultipartFormParameterAsInteger(request, "pollutantId");
			groupName = ApiUtil.getMultipartFormParameterAsString(request, "groupName");
			userLayerName = ApiUtil.getMultipartFormParameterAsString(request, "userLayerName");
			aqYear = ApiUtil.getMultipartFormParameterAsString(request, "aqYear");
			source = ApiUtil.getMultipartFormParameterAsString(request, "source");
			dataType = ApiUtil.getMultipartFormParameterAsString(request, "dataType");
			description = ApiUtil.getMultipartFormParameterAsString(request, "description");
			gridId = ApiUtil.getMultipartFormParameterAsInteger(request, "gridId");
		} catch (NumberFormatException e) {
			e.printStackTrace();
			return CoreApi.getErrorResponseInvalidId(request, response);
		} catch (IllegalArgumentException e) {
			e.printStackTrace();
			return CoreApi.getErrorResponseInvalidId(request, response);
		}

		if(userLayerName == null) userLayerName = "";

		ValidationMessage validationMsg = new ValidationMessage();

		if(pollutantId == null || gridId == null) {
			response.type("application/json");
			response.status(400);
			validationMsg.success=false;
			validationMsg.messages.add(new ValidationMessage.Message("error","Missing one or more required parameters: pollutantId, gridId."));
			return CoreApi.transformValMsgToJSON(validationMsg);
		}

		// Determine if this is an admin-shared upload
		Short shareScope = Constants.SHARING_NONE;
		String shareScopeStr = ApiUtil.getMultipartFormParameterAsString(request, "shareScope");
		if (shareScopeStr != null && !shareScopeStr.isEmpty()) {
			try {
				shareScope = Short.parseShort(shareScopeStr);
			} catch (NumberFormatException e) {
				shareScope = Constants.SHARING_NONE;
			}
		}
		if (shareScope.equals(Constants.SHARING_ALL) && !CoreApi.isAdmin(userProfile)) {
			return CoreApi.getErrorResponseForbidden(request, response);
		}
		// Shared records use null user_id 
		// private records use the submitter's id.
		String effectiveUserId = shareScope.equals(Constants.SHARING_ALL) ? null : userProfile.get().getId();

		//check file types are csv. Make sure layer names do not already exist in the database
		String filename = "";
		int fileCount = 0;

		List<String> layerNames = shareScope.equals(Constants.SHARING_ALL)
			? AirQualityUtil.getExistingLayerNamesForPollutant(pollutantId)
			: AirQualityUtil.getExistingLayerNamesByUser(pollutantId, userProfile.get().getId());
		try {
			for(Part part : request.raw().getParts()){
				//Files parts will be named file0, file1, and so on.
				if(part.getName().startsWith("file")){
					fileCount++;
					//check layer name
					String layerName = userLayerName;
					filename = part.getSubmittedFileName();
					if(layerName.isEmpty())layerName = filename;
					if (layerNames.contains(layerName.toLowerCase())) {
						validationMsg.success = false;
						if (shareScope.equals(Constants.SHARING_ALL)) {
							var conflictRecord = AirQualityUtil.getLayerConflictRecord(pollutantId, layerName);
							String conflictOwner = conflictRecord != null ? conflictRecord.get(AIR_QUALITY_LAYER.USER_ID) : null;
							String errorMsg;
							if (conflictOwner == null || conflictRecord.get(AIR_QUALITY_LAYER.SHARE_SCOPE).equals(Constants.SHARING_ALL)) {
								errorMsg = "A shared layer named \"" + layerName + "\" already exists.";
							} else {
								errorMsg = "The name \"" + layerName + "\" is already used by a private record belonging to user '" + conflictOwner + "'. Choose a different name.";
							}
							validationMsg.messages.add(new ValidationMessage.Message("error", errorMsg));
						} else {
							validationMsg.messages.add(new ValidationMessage.Message("error", "A layer named " + layerName + " already exists. Please use a different name."));
						}
						response.type("application/json");
						return CoreApi.transformValMsgToJSON(validationMsg);
					}
					//check file type
					String contentType = part.getContentType();	
					if (contentType != null && contentType.contains("/")) {
						String contentTypeEnd = contentType.split("/")[1].toLowerCase();
						if (!(contentTypeEnd.equals("csv") || (contentTypeEnd.equals("vnd.ms-excel") && filename.endsWith(".csv")))){
							validationMsg.success = false;
							validationMsg.messages.add(new ValidationMessage.Message("error","file " + filename + " is not a csv."));
							response.type("application/json");
							return CoreApi.transformValMsgToJSON(validationMsg);
						};
					}
				}		
			}
		} catch (Exception e) {
			e.printStackTrace();
			log.error("Error uploading AQ file " + filename, e);
			response.type("application/json");
			validationMsg.success=false;
			validationMsg.messages.add(new ValidationMessage.Message("error","Error occurred uploading your AQ file(s)."));
			return CoreApi.transformValMsgToJSON(validationMsg);
		} 

		// Final validation that groupName was included if user is uploading multiple files
		if(fileCount > 1 && (groupName == null || groupName.isEmpty())) {
			response.type("application/json");
			response.status(400);
			validationMsg.success=false;
			validationMsg.messages.add(new ValidationMessage.Message("error","Group Name is required when uploading multiple files."));
			return CoreApi.transformValMsgToJSON(validationMsg);
		}

		//store files in Filestore		
		try {
			for(Part part : request.raw().getParts()){
				if(part.getName().startsWith("file")){
					filename = part.getSubmittedFileName();
					String layerName = userLayerName;
					if(layerName.equals(""))layerName = filename;				
					InputStream is = part.getInputStream();
					ObjectMapper mapper = new ObjectMapper();				
					ObjectNode paramsNode = mapper.createObjectNode();
					paramsNode.put("pollutantId", pollutantId);
					paramsNode.put("gridId", gridId);
					paramsNode.put("aqYear", aqYear);
					paramsNode.put("description", description);
					paramsNode.put("source", source);
					paramsNode.put("dataType", dataType);
					paramsNode.put("groupName", groupName);
					paramsNode.put("filename", filename);
					paramsNode.put("layerName", layerName);
					if (effectiveUserId != null) { paramsNode.put("userId", effectiveUserId); } else { paramsNode.putNull("userId"); }
					paramsNode.put("shareScope", shareScope);
					Integer filestoreId = 0;
					filestoreId = FilestoreUtil.putFile(is, filename, Constants.FILE_TYPE_AQ, userProfile.get().getId(), paramsNode.toString());
					if (csvFilestoreIds !=null && csvFilestoreIds.containsKey(layerName)){
						log.error("More than one selected AQ files have the same name " + layerName);
						response.type("application/json");
						validationMsg.success=false;
						validationMsg.messages.add(new ValidationMessage.Message("error","More than one selected AQ files have the same name" + layerName));
						// Delete files already stored in filestore
						for (Map.Entry<String, Integer> entry : csvFilestoreIds.entrySet()) {
							FilestoreUtil.deleteFile(entry.getValue());
						}
						return CoreApi.transformValMsgToJSON(validationMsg);
					};
					csvFilestoreIds.put(layerName, filestoreId);
				}
								
			}
		} catch (Exception e) {
			e.printStackTrace();
			log.error("Error saving AQ file " + filename, e);
			response.type("application/json");
			validationMsg.success=false;
			validationMsg.messages.add(new ValidationMessage.Message("error","Error occurred saving your AQ file(s)."));
			// Delete files already stored in filestore
			for (Map.Entry<String, Integer> entry : csvFilestoreIds.entrySet()) {
				FilestoreUtil.deleteFile(entry.getValue());
			}
			return CoreApi.transformValMsgToJSON(validationMsg);
		} 

		//Validate csv files
		for(Map.Entry<String, Integer> myMap : csvFilestoreIds.entrySet()){
			Integer filestoreId = myMap.getValue();
			File csvFile = FilestoreUtil.getFile(filestoreId);

			validationMsg.messages.add(new ValidationMessage.Message("layer",myMap.getKey()));
			boolean layerHasMessage = false;
			
			try (CSVReader csvReader = new CSVReader (new FileReader(csvFile))) {
				
				AirQualityLayerRecord aqRecord=null;
				int columnIdx=-999;
				int rowIdx=-999;
				int metricIdx=-999;
				int seasonalMetricIdx=-999;
				int annualMetricIdx=-999;
				int valuesIdx=-999;
				
				Map<String, Integer> pollutantMetricIdLookup = new HashMap<>();		
				Map<String, Integer> seasonalMetricIdLookup = new HashMap<>();		
				Map<String, Integer> statisticIdLookup = new HashMap<>();

				String[] record;
				
				//step 1: verify column names 
				// Read the header
				// allow either "column" or "col"; "values" or "value"
				// todo: warn or abort when both "column" and "col" exist.
				
				record = csvReader.readNext();
				for(int i=0; i < record.length; i++) {
					switch(record[i].toLowerCase().replace(" ", "")) {
					case "column":					
						if(columnIdx==-999) {
							columnIdx=i;
						}
						else {
							layerHasMessage = true;
							validationMsg.success = false;
							ValidationMessage.Message msg = new ValidationMessage.Message();
							msg.message = "File has both 'col' and 'column' fields.";
							msg.type = "error";
							validationMsg.messages.add(msg);
						}
						break;
					case "col":
						if(columnIdx==-999) {
							columnIdx=i;
						}
						else {
							layerHasMessage = true;
							validationMsg.success = false;
							ValidationMessage.Message msg = new ValidationMessage.Message();
							msg.message = "File has both 'col' and 'column' fields";
							msg.type = "error";
							validationMsg.messages.add(msg);
						}
						break;
					case "row":
						rowIdx=i;
						break;
					case "metric":
						metricIdx=i;
						break;
					case "seasonalmetric":
						seasonalMetricIdx=i;
						break;
					case "annualmetric":
						annualMetricIdx=i;
						break;
					case "statistic":
						annualMetricIdx=i;
						break;
					case "values":
						valuesIdx=i;
						break;
					case "value":
						valuesIdx=i;
						break;
					}
				}
				String tmp = AirQualityUtil.validateModelColumnHeadings(columnIdx, rowIdx, metricIdx, seasonalMetricIdx, annualMetricIdx, valuesIdx);
				if(tmp.length() > 0) {
					
					log.debug("AQ dataset posted - columns are missing: " + tmp);
					layerHasMessage = true;
					validationMsg.success = false;
					ValidationMessage.Message msg = new ValidationMessage.Message();
					msg.message = "The following columns are missing: " + tmp;
					msg.type = "error";
					validationMsg.messages.add(msg);
					continue;
				}
				
				pollutantMetricIdLookup = AirQualityUtil.getPollutantMetricIdLookup(pollutantId);
				seasonalMetricIdLookup = AirQualityUtil.getSeasonalMetricIdLookup(pollutantId);
				statisticIdLookup = ApiUtil.getStatisticIdLookup();
				
				//We might also need to clean up the header. Or, maybe we should make this a transaction?
				
				//step 2: make sure file has > 0 rows. Check rowCount after while loop.
				int rowCount = 0;
				int countColTypeError = 0;
				int countRowTypeError = 0;
				int countMissingMetric = 0;
				int countValueTypeError = 0;
				int countValueError = 0;
				List<String> lstUndefinedMetric = new ArrayList<String>();
				List<String> lstUndefinedSeasonalMetric = new ArrayList<String>();
				List<String> lstUndefinedStatistics = new ArrayList<String>();
				List<String> lstDupMetricCombo = new ArrayList<String>();
				
				Map<String, Integer> dicUniqueMetric = new HashMap<String,Integer>();	

				while ((record = csvReader.readNext()) != null) {				
					rowCount ++;
					
					//step 3: Verify data types for each field
					String str = "";
					//column is required and should be an integer
					str = record[columnIdx];
					if(str.isEmpty() || !str.matches("-?\\d+")) {
						//errorMsg +="record #" + String.valueOf(rowCount + 1) + ": " +  "column value " + str + " is not a valid integer." + "\r\n";
						countColTypeError++;
					}
					//row is required and should be an integer
					str = record[rowIdx];
					//question: or use Integer.parseInt(str)??
					if(str.isEmpty() || !str.matches("-?\\d+")) {
						//errorMsg +="record #" + String.valueOf(rowCount + 1) + ": " +  "row value " + str + " is not a valid integer."+ "\r\n";
						countRowTypeError++;
					}
					//metric is required and should be defined.
					str = record[metricIdx].toLowerCase();
					if(str.isEmpty()) {
						//errorMsg +="record #" + String.valueOf(rowCount + 1) + ": " +  "Metric value is missing on line " + Integer.toString(rowCount)+ "\r\n";
						countMissingMetric ++;
					}
					else if(!pollutantMetricIdLookup.containsKey(str) ) {
						//errorMsg +="record #" + String.valueOf(rowCount + 1) + ": " +  "Metric value " + str + " is not defined."+ "\r\n";
						if (!lstUndefinedMetric.contains(String.valueOf(str))) {
							lstUndefinedMetric.add(String.valueOf(str));
						}
					}
					
					//seasonal metric is not required and should be defined (seasonalMetricIdLookup = pollutant metric + "~" + seasonal metric).
					//SKIP THIS VALIDATION FOR NOW SINCE WE'LL CREATE IT DYNAMICALLY BELOW
					/*
					str = record[metricIdx].toLowerCase() + "~" + record[seasonalMetricIdx].toLowerCase();
					if("".equals(str)) {
						//Seasonal metric is not required.
					}
					else if(!seasonalMetricIdLookup.containsKey(str) ) {
						//errorMsg +="record #" + String.valueOf(rowCount + 1) + ": " +  "Seasonal Metric value " + record[seasonalMetricIdx] + " is not defined."+ "\r\n";
						if (!lstUndefinedSeasonalMetric.contains(String.valueOf(str))) {
							lstUndefinedSeasonalMetric.add(String.valueOf(str));
						}
					}
					*/
					//annual metric aka annual statistic can be either blank or a valid value
					str = record[annualMetricIdx].toLowerCase();
					if(!statisticIdLookup.containsKey(str) && !str.equals("")) {
						//errorMsg +="record #" + String.valueOf(rowCount + 1) + ": " +  "Annual Metric value " + str + " is not a valid method."+ "\r\n";
						if (!lstUndefinedStatistics.contains(String.valueOf(str))) {
							lstUndefinedStatistics.add(String.valueOf(str));
						}
					}
					
					//value/values should be a double and >= 0
					str = record[valuesIdx];
					try {
						double dbl = Double.parseDouble(str);
						if (dbl<0) {
							//errorMsg +="record #" + String.valueOf(rowCount + 1) + ": " +  "Value " + str + " is not a valid as it is less than 0."+ "\r\n";
							countValueError ++;
						}
					}
					catch(NumberFormatException e){
						//errorMsg +="record #" + String.valueOf(rowCount + 1) + ": " +  "Value " + str + " is not a valid double."+ "\r\n";
						countValueTypeError ++;
					}
					
					//metric-seasonal metric-annual statistics should be unique
					str = record[columnIdx].toString() 
							+ "~" + record[rowIdx].toLowerCase() 
							+ "~" + record[metricIdx].toLowerCase() 
							+ "~" + record[seasonalMetricIdx].toLowerCase() 
							+ "~" + record[annualMetricIdx].toLowerCase();
					if(!dicUniqueMetric.containsKey(str)) {
						dicUniqueMetric.put(str,rowCount + 1);
					}
					else {
						//errorMsg += "record #" + String.valueOf(rowCount + 1) + ": " + "Duplicate metric" +  "\r\n";
						if(!lstDupMetricCombo.contains(str)) {
							lstDupMetricCombo.add(str);
						}
					}
				}	
				
				// get grid definition record count
				String gridName = GridDefinitionApi.getGridDefinitionName(gridId);
				String gridTableName = GridDefinitionApi.getGridDefinitionTableName(gridId);
				Integer gridRecordCount = DSL.using(JooqUtil.getJooqConfiguration())
					.select(DSL.count())
					.from(DSL.table(gridTableName))
					.fetchOne(DSL.count());
				Integer aqRecordCount = rowCount;
				Double lowerThreshold = gridRecordCount * 0.5; // 50% less
				Double upperThreshold = gridRecordCount * 2.04; // 104% more (to allow 12km full surfaces to be mapped onto the 12km clipped grid)
				
				//summarize validation message
				if(countColTypeError>0) {
					layerHasMessage = true;
					validationMsg.success = false;
					ValidationMessage.Message msg = new ValidationMessage.Message();
					String strRecord = "";
					if(countColTypeError == 1) {
						strRecord = String.valueOf(countColTypeError) + " record has Column values not a valid integer.";
					}
					else {
						strRecord = String.valueOf(countColTypeError) + " records have Column values that are not valid integers.";
					}
					msg.message = strRecord + "";
					msg.type = "error";
					validationMsg.messages.add(msg);
				}
				if(countRowTypeError>0) {
					layerHasMessage = true;
					validationMsg.success = false;
					ValidationMessage.Message msg = new ValidationMessage.Message();
					String strRecord = "";
					if(countRowTypeError == 1) {
						strRecord = String.valueOf(countRowTypeError) + " record has Row values not a valid integer.";
					}
					else {
						strRecord = String.valueOf(countRowTypeError) + " records have Row values that are not valid integers.";
					}
					msg.message = strRecord + "";
					msg.type = "error";
					validationMsg.messages.add(msg);
				}
				if(countValueTypeError > 0) {
					layerHasMessage = true;
					validationMsg.success = false;
					ValidationMessage.Message msg = new ValidationMessage.Message();
					String strRecord = "";
					if(countValueTypeError == 1) {
						strRecord = String.valueOf(countValueTypeError) + " record contains an unexpected air quality value.";
					}
					else {
						strRecord = String.valueOf(countValueTypeError) + " records contain unexpected air quality values.";
					}
					msg.message = strRecord + " Each record must contain a single, positive numeric value.";
					msg.type = "error";
					validationMsg.messages.add(msg);
				}
				if(countValueError > 0) {
					layerHasMessage = true;
					validationMsg.success = false;
					ValidationMessage.Message msg = new ValidationMessage.Message();
					String strRecord = "";
					if(countValueError == 1) {
						strRecord = String.valueOf(countValueError) + " record has";
					}
					else {
						strRecord = String.valueOf(countValueError) + " records have";
					}
					msg.message = strRecord + " air quality values below zero.";
					msg.type = "error";
					validationMsg.messages.add(msg);
				}
				if(countMissingMetric>0) {
					layerHasMessage = true;
					validationMsg.success = false;
					ValidationMessage.Message msg = new ValidationMessage.Message();
					String strRecord = "";
					if(countMissingMetric == 1) {
						strRecord = String.valueOf(countMissingMetric) + " record is missing a Metric value.";
					}
					else {
						strRecord = String.valueOf(countMissingMetric) + " records are missing Metric values.";
					}
					msg.message = strRecord + "";
					msg.type = "error";
					validationMsg.messages.add(msg);
				}
				if(lstUndefinedMetric.size()>0) {
					layerHasMessage = true;
					validationMsg.success = false;
					ValidationMessage.Message msg = new ValidationMessage.Message();
					msg.message = "The following Metrics are not defined: " + String.join(",", lstUndefinedMetric) + ".";
					msg.type = "error";
					validationMsg.messages.add(msg);
				}
				if(lstUndefinedSeasonalMetric.size()>0) {
					//lstUndefinedSeasonalMetric currently contains Metric~SeasonalMetric. Extract Seasonal Metric
					for (int i = 0; i < lstUndefinedSeasonalMetric.size();i++) {
						String smold = lstUndefinedSeasonalMetric.get(i);					
						lstUndefinedSeasonalMetric.set(i,smold.substring(smold.lastIndexOf('~') + 1));
					}
					layerHasMessage = true;
					validationMsg.success = false;
					ValidationMessage.Message msg = new ValidationMessage.Message();
					msg.message = "The following Seasonal Metrics are not defined: " + String.join(",", lstUndefinedSeasonalMetric)+ ".";
					msg.type = "error";
					validationMsg.messages.add(msg);
				}
				if(lstUndefinedStatistics.size()>0) {
					layerHasMessage = true;
					validationMsg.success = false;
					ValidationMessage.Message msg = new ValidationMessage.Message();
					msg.message = "The following Annual Statistics are not valid: " + String.join(",", lstUndefinedStatistics)+ ".";
					msg.type = "error";
					validationMsg.messages.add(msg);
				}
				if(lstDupMetricCombo.size()>0) {
					layerHasMessage = true;
					validationMsg.success = false;
					ValidationMessage.Message msg = new ValidationMessage.Message();
					msg.message = "The following Metric combinations are not unique: " + String.join(",", lstDupMetricCombo)+ ".";
					msg.type = "error";
					validationMsg.messages.add(msg);
				}
				if (aqRecordCount <= lowerThreshold || aqRecordCount >= upperThreshold) {
					layerHasMessage = true;
					validationMsg.success = false;
					ValidationMessage.Message msg = new ValidationMessage.Message();
					msg.message = "The air quality surface contains an incompatible number of records under the specified grid definition of " + gridName + ".";
					msg.type = "error";
					validationMsg.messages.add(msg);
				} else if (aqRecordCount != gridRecordCount) {
					layerHasMessage = true;
					ValidationMessage.Message msg = new ValidationMessage.Message();
					msg.message = "The air quality surface contains a different number of records than the specified grid definition of " + gridName + ".";
					msg.type = "warning";
					validationMsg.messages.add(msg);
				}
			} catch (Exception e) {
				log.error("Error validating AQ file", e);
				validationMsg.success=false;
				validationMsg.messages.add(new ValidationMessage.Message("error","Error occurred during validation of air quality file."));
				continue;
			}
			if (!layerHasMessage) {
				validationMsg.messages.removeIf(m -> m.type.equals("layer") && m.message.equals(myMap.getKey()));
			}
		}

		if(!validationMsg.success) {
			// Delete files already stored in filestore
			for (Map.Entry<String, Integer> entry : csvFilestoreIds.entrySet()) {
				FilestoreUtil.deleteFile(entry.getValue());
			}
			response.type("application/json");
			response.status(400);
			return CoreApi.transformValMsgToJSON(validationMsg); 
		}
		
		// Add files to task processor
		ObjectMapper mapper = new ObjectMapper();				
		ObjectNode paramsNode = mapper.createObjectNode();				

		paramsNode.put("groupName", groupName);
		if (effectiveUserId != null) { paramsNode.put("userId", effectiveUserId); } else { paramsNode.putNull("userId"); }
		paramsNode.put("shareScope", shareScope);
		paramsNode.put("pollutantId", pollutantId);
		paramsNode.put("aqYear", aqYear);
		paramsNode.put("source", source);
		paramsNode.put("dataType", dataType);
		paramsNode.put("description", description);
		paramsNode.put("gridId", gridId);
		
		String firstLayerName = null;
		ArrayNode filesArray = mapper.createArrayNode();
		for (Map.Entry<String, Integer> entry : csvFilestoreIds.entrySet()) {
			ObjectNode file = mapper.createObjectNode();
			if(firstLayerName == null) {
				firstLayerName = entry.getKey();
			}
			file.put("layerName", entry.getKey());
			file.put("filestoreId", entry.getValue());
			filesArray.add(file);
		}
		paramsNode.set("files",filesArray);
		
		TaskBatchRecord rec = DSL.using(JooqUtil.getJooqConfiguration("BenMAP Server"))
		.insertInto(TASK_BATCH, TASK_BATCH.NAME, TASK_BATCH.PARAMETERS, TASK_BATCH.USER_ID, TASK_BATCH.SHARING_SCOPE)
		.values("Air Quality import: " + (groupName==null || groupName.isEmpty() ? firstLayerName : groupName), paramsNode.toString(), effectiveUserId, shareScope)
		.returning(TASK_BATCH.ID).fetchOne();
		Integer batchTaskId = rec.getId();

		//TODO: Right now, we create a single "task" record that includes a list of all files in the parameters.
		//If desired, we could refactor this piece to create a separate task record for each surface which would allow
		//them to be processed in parallel if faster performance is desired.
		Task aqImportTask = new Task();
		aqImportTask.setUserIdentifier(userProfile.get().getId());
		aqImportTask.setType(Constants.TASK_TYPE_AQ_IMPORT);
		aqImportTask.setBatchId(batchTaskId);
		aqImportTask.setName("Air Quality import: " + groupName);
		aqImportTask.setParameters(paramsNode.toString());
		String aqImportTaskUUID = UUID.randomUUID().toString();
		aqImportTask.setUuid(aqImportTaskUUID);
		TaskQueue.writeTaskToQueue(aqImportTask);

		ObjectNode responseNode = (ObjectNode)CoreApi.transformValMsgToJSON(validationMsg); 

		response.type("application/json");
		response.status(200);
		responseNode.put("message", csvFilestoreIds.entrySet().size() + " AQ files saved for processing.");
		return responseNode;
	}
	
	// This version of this method is used when an error occurs during AQ surface upload to clean up
	public static void deleteAirQualityLayerDefinition(Integer aqLayerId, Optional<UserProfile> userProfile) {
		DSLContext create = DSL.using(JooqUtil.getJooqConfiguration());
		try {
			create.deleteFrom(AIR_QUALITY_CELL).where(AIR_QUALITY_CELL.AIR_QUALITY_LAYER_ID.eq(aqLayerId)).execute();
			create.deleteFrom(AIR_QUALITY_LAYER_METRICS).where(AIR_QUALITY_LAYER_METRICS.AIR_QUALITY_LAYER_ID.eq(aqLayerId)).execute();
			create.deleteFrom(AIR_QUALITY_LAYER).where(AIR_QUALITY_LAYER.ID.eq(aqLayerId)).execute();
		} catch (Exception e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
			// We want to silently fail in this case. At least we tried to clean up.
		}
	}

	/**
	 * Deletes an air quality layer definition from the database (aq layer id is a request parameter).
	 * @param request
	 * @param response
	 * @param userProfile
	 * @return
	 */
	public static Object deleteAirQualityLayerDefinition(Request request, Response response, Optional<UserProfile> userProfile) {
		
		Integer id;
		try {
			id = Integer.valueOf(request.params("id"));
		} catch (NumberFormatException e) {
			e.printStackTrace();
			return CoreApi.getErrorResponseInvalidId(request, response);
		} 
		DSLContext create = DSL.using(JooqUtil.getJooqConfiguration());
		
		AirQualityLayerRecord layerResult = create.selectFrom(AIR_QUALITY_LAYER).where(AIR_QUALITY_LAYER.ID.eq(id)).fetchAny();
		if(layerResult == null) {
			return CoreApi.getErrorResponseNotFound(request, response);
		}
		
		//Nobody can delete shared layers
		//All users can delete their own layers
		//Admins can delete any non-shared layers
		if(layerResult.getShareScope() == Constants.SHARING_ALL || !(layerResult.getUserId().equalsIgnoreCase(userProfile.get().getId()) || CoreApi.isAdmin(userProfile)) )  {
			return CoreApi.getErrorResponseForbidden(request, response);
		}
		
		int cellRows = create.deleteFrom(AIR_QUALITY_CELL).where(AIR_QUALITY_CELL.AIR_QUALITY_LAYER_ID.eq(id)).execute();
		int statRows = create.deleteFrom(AIR_QUALITY_LAYER_METRICS).where(AIR_QUALITY_LAYER_METRICS.AIR_QUALITY_LAYER_ID.eq(id)).execute();
		int headerRows = create.deleteFrom(AIR_QUALITY_LAYER).where(AIR_QUALITY_LAYER.ID.eq(id)).execute();

		
		if(cellRows + statRows + headerRows == 0) {
			return CoreApi.getErrorResponse(request, response, 400, "Unknown error");
		} else {
			response.status(204);
			return response;
		}
	} 

	public static Object archiveAirQualityLayerDefinition(Request request, Response response, Optional<UserProfile> userProfile) {
	
		ValidationMessage validationMsg = new ValidationMessage();
		Integer id;

		try {
			id = Integer.valueOf(request.params("id"));
		} catch (NumberFormatException e) {
			e.printStackTrace();
			return CoreApi.getErrorResponseInvalidId(request, response);
		} 
		DSLContext create = DSL.using(JooqUtil.getJooqConfigurationUnquoted());
		
		AirQualityLayerRecord airQualityResult = create.selectFrom(AIR_QUALITY_LAYER).where(AIR_QUALITY_LAYER.ID.eq(id)).fetchAny();
		if(airQualityResult == null) {
			return CoreApi.getErrorResponseNotFound(request, response);
		}

		//Admins can archive any air quality layer
		if(!CoreApi.isAdmin(userProfile))  {
			return CoreApi.getErrorResponseForbidden(request, response);
		}

		airQualityResult.setArchived((short) 1);

		airQualityResult.store();

		response.type("application/json");
		validationMsg.success = true;
		return CoreApi.transformValMsgToJSON(validationMsg); 
	}
	
	/**
	 * 
	 * @param filterValue
	 * @return a condition object representing an air quality layer filter condition.
	 */
	private static Condition buildAirQualityLayersFilterCondition(String filterValue) {

		Condition filterCondition = DSL.trueCondition();
		Condition searchCondition = DSL.falseCondition();

		Integer filterValueAsInteger = DataConversionUtil.getFilterValueAsInteger(filterValue);
		Long filterValueAsLong = DataConversionUtil.getFilterValueAsLong(filterValue);
		Double filterValueAsDouble = DataConversionUtil.getFilterValueAsDouble(filterValue);
		Date filterValueAsDate = DataConversionUtil.getFilterValueAsDate(filterValue, "MM/dd/yyyy");
		
		searchCondition = 
				searchCondition.or(AIR_QUALITY_LAYER.NAME
						.containsIgnoreCase(filterValue));

		searchCondition = 
				searchCondition.or(GRID_DEFINITION.NAME
						.containsIgnoreCase(filterValue));

		if (null != filterValueAsInteger) {
			searchCondition = 
					searchCondition.or(AIR_QUALITY_LAYER_METRICS.CELL_COUNT
							.eq(filterValueAsInteger));
		}

		if (null != filterValueAsDouble) {
			searchCondition = 
					searchCondition.or(AIR_QUALITY_LAYER_METRICS.MEAN_VALUE
							.eq(filterValueAsDouble));		
		}
		
		filterCondition = filterCondition.and(searchCondition);

		return filterCondition;
	}

	/**
	 * 
	 * @param filterValue
	 * @return a condition object representing an air quality cell filter condition.
	 */
	private static Condition buildAirQualityCellsFilterCondition(String filterValue) {

		Condition filterCondition = DSL.trueCondition();
		Condition searchCondition = DSL.falseCondition();

		Integer filterValueAsInteger = DataConversionUtil.getFilterValueAsInteger(filterValue);
		Long filterValueAsLong = DataConversionUtil.getFilterValueAsLong(filterValue);
		Double filterValueAsDouble = DataConversionUtil.getFilterValueAsDouble(filterValue);
		BigDecimal filterValueAsBigDecimal = DataConversionUtil.getFilterValueAsBigDecimal(filterValue);
		Date filterValueAsDate = DataConversionUtil.getFilterValueAsDate(filterValue, "MM/dd/yyyy");
		

		searchCondition = 
				searchCondition.or(POLLUTANT_METRIC.NAME
						.containsIgnoreCase(filterValue));

		searchCondition = 
				searchCondition.or(SEASONAL_METRIC.NAME
						.containsIgnoreCase(filterValue));

		searchCondition = 
				searchCondition.or(STATISTIC_TYPE.NAME
						.containsIgnoreCase(filterValue));


		if (null != filterValueAsInteger) {

			searchCondition = 
					searchCondition.or(AIR_QUALITY_CELL.GRID_COL
							.eq(filterValueAsInteger));

			searchCondition = 
					searchCondition.or(AIR_QUALITY_CELL.GRID_ROW
							.eq(filterValueAsInteger));
		}

		if (null != filterValueAsDouble) {
			searchCondition = 
					searchCondition.or(AIR_QUALITY_CELL.VALUE
							.eq(filterValueAsDouble));		
		}
		
		filterCondition = filterCondition.and(searchCondition);

		return filterCondition;
	}

	/**
	 * Sets the sort order of the air quality layers.
	 * @param sortBy
	 * @param descending
	 * @param orderFields
	 */
	private static void setAirQualityLayersSortOrder(
			String sortBy, Boolean descending, List<OrderField<?>> orderFields) {
		// sortBy is client input: only ever use it as a validated, quoted identifier
		sortBy = SortUtil.safeSortBy(sortBy);
		
		if (!"".equals(sortBy)) {
			
			SortOrder sortDirection = SortOrder.ASC;
			Field<?> sortField = null;
			
			sortDirection = descending ? SortOrder.DESC : SortOrder.ASC;
			
			switch (sortBy) {
			case "name":
				sortField = SortUtil.sortField(sortBy);
				break;

			case "grid_definition_name":
				sortField = SortUtil.sortField(sortBy);
				break;

			case "cell_count":
				sortField = SortUtil.sortField(sortBy);
				break;

			case "mean_value":
				sortField = SortUtil.sortField(sortBy);
				break;

			default:
				sortField = SortUtil.sortField(sortBy);
				break;
			}
			
			orderFields.add(sortField.sort(sortDirection));
			
		} else {
			orderFields.add(DSL.field("name", String.class.getName()).sort(SortOrder.ASC));	
		}
	}

	/**
	 * Sets the sort order of the air quality cells.
	 * @param sortBy
	 * @param descending
	 * @param orderFields
	 */
	private static void setAirQualityCellsSortOrder(
			String sortBy, Boolean descending, List<OrderField<?>> orderFields) {
		// sortBy is client input: only ever use it as a validated, quoted identifier
		sortBy = SortUtil.safeSortBy(sortBy);
		
		if (null != sortBy) {
			
			SortOrder sortDirection = SortOrder.ASC;
			Field<?> sortField = null;
			
			sortDirection = descending ? SortOrder.DESC : SortOrder.ASC;
			
			switch (sortBy) {
			case "grid_col":
				sortField = SortUtil.sortField(sortBy);
				orderFields.add(sortField.sort(sortDirection));
				break;

			case "grid_row":
				sortField = SortUtil.sortField(sortBy);
				orderFields.add(sortField.sort(sortDirection));
				break;

			case "seasonal_metric":
				sortField = SortUtil.sortField(sortBy);
				orderFields.add(sortField.sort(sortDirection));
				break;

			case "annual_metric":
				sortField = SortUtil.sortField(sortBy);
				orderFields.add(sortField.sort(sortDirection));
				break;

			case "value":
				sortField = SortUtil.sortField(sortBy);
				orderFields.add(sortField.sort(sortDirection));
				break;

			default:
				//System.out.println("... in default...");
				orderFields.add(DSL.field("grid_col", Integer.class.getName()).sort(SortOrder.ASC));	
				orderFields.add(DSL.field("grid_row", Integer.class.getName()).sort(SortOrder.ASC));	
				break;
			}
			
		} else {
			orderFields.add(DSL.field("grid_col", Integer.class.getName()).sort(SortOrder.ASC));	
			orderFields.add(DSL.field("grid_row", Integer.class.getName()).sort(SortOrder.ASC));	
		}
	}

}
