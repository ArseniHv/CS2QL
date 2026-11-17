// The compiler: grammar, AST, semantic analysis, logical plan and SQL generation. No Spring and no database
// connection; the dataset is seen only through the Catalog interface.
plugins {
    antlr
}

dependencies {
    antlr(libs.antlr.tool)
    implementation(libs.antlr.runtime)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

// The antlr plugin puts the whole ANTLR tool on the api classpath. Only the runtime belongs there.
configurations.api {
    setExtendsFrom(extendsFrom.filterNot { it.name == "antlr" })
}

tasks.generateGrammarSource {
    packageName = "io.github.arsenihv.cs2ql.core.grammar"
    arguments.addAll(listOf("-visitor", "-no-listener", "-Werror"))
}

// Generated parsers leak `this` from their constructors, which -Xlint:all reports. Our own code still compiles
// with every other lint as an error.
tasks.compileJava {
    options.compilerArgs.add("-Xlint:-this-escape")
}

// Tests read docs/examples.md, and golden SQL files can be rewritten with -PupdateGolden=true.
tasks.test {
    systemProperty("cs2ql.root", rootDir.absolutePath)
    systemProperty("cs2ql.updateGolden", providers.gradleProperty("updateGolden").getOrElse("false"))
    inputs.file(rootProject.file("docs/examples.md")).withPropertyName("examples")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
