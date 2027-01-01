package ee.schimke.livery.live

/** Marks live templates, an experiment: the API, and what a live template's document holds, may change in any release. */
@RequiresOptIn(message = "Live templates are an experiment.")
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
annotation class ExperimentalLiveryLive
