package com.travelassistant.core

/** Declared limits of every worker, in one place. */
object Workers {
    val LOAD_PREFERENCES = WorkerSpec("load preferences", timeoutMs = 2_000)
    val GET_LOCATION = WorkerSpec("get location", timeoutMs = 15_000)
    /** Several requests one after another; it keeps to its own time and does not repeat them. */
    val FETCH_PLACES = WorkerSpec("fetch places", timeoutMs = 110_000)
    val FILTER_PLACES = WorkerSpec("filter places", timeoutMs = 1_000)
    val SCORE_ON_PHONE = WorkerSpec("score on phone", timeoutMs = 1_000)
    /** Run once per model: the main one, then the backup. */
    val SCORE_WITH_DECISIONS = WorkerSpec("score with Decisions API", timeoutMs = 15_000)
    val PICK_PLACES = WorkerSpec("pick places", timeoutMs = 1_000)
    val CHECK_CAR_ROADS = WorkerSpec("check car roads", timeoutMs = 10_000, retries = 1)
    val ROAD_DISTANCES = WorkerSpec("road distances", timeoutMs = 12_000, retries = 1)
    /** One place the matrix could not answer. */
    val ONE_ROAD_DISTANCE = WorkerSpec("one road distance", timeoutMs = 8_000)
    val SEARCH_TOWN = WorkerSpec("search town", timeoutMs = 10_000, retries = 1)
    val FETCH_ROUTES = WorkerSpec("fetch routes", timeoutMs = 20_000, retries = 1)
    val OTHER_ROUTE = WorkerSpec("find another route", timeoutMs = 12_000)
    val CHECK_ROUTE_ROADS = WorkerSpec("check route roads", timeoutMs = 12_000, retries = 1)
    val SAVE_AREA_MAP = WorkerSpec("save area map", timeoutMs = 600_000)
    /** Run once per model: the main one, then the backup. */
    val CHOOSE_SONGS = WorkerSpec("choose songs", timeoutMs = 20_000, retries = 1)
    val FETCH_HELP = WorkerSpec("fetch help places", timeoutMs = 75_000, retries = 1)
    val FETCH_RULES = WorkerSpec("fetch access rules", timeoutMs = 75_000, retries = 1)
    val FETCH_STOPS = WorkerSpec("fetch stops", timeoutMs = 45_000)
}
