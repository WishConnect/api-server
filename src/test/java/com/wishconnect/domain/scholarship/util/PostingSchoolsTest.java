package com.wishconnect.domain.scholarship.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PostingSchoolsTest {

	private static final Pattern SOURCE = Pattern.compile("(?:source: |\")(UNIV_[A-Z]+)(?=\"|\\s|$)", Pattern.MULTILINE);

	@Test
	@DisplayName("수집하는 모든 대학 출처에 게시 대학 이름이 있다")
	void coversEveryCollectedSource() throws IOException {
		Stream<String> sources = SOURCE.matcher(Files.readString(Path.of("src/main/resources/application.yml")))
				.results().map(match -> match.group(1));
		try (Stream<Path> files = Files.walk(
				Path.of("src/main/java/com/wishconnect/domain/scholarship/collector"))) {
			Stream<String> collectors = files.filter(Files::isRegularFile).toList().stream()
					.flatMap(file -> SOURCE.matcher(read(file)).results().map(match -> match.group(1)));
			assertThat(Stream.concat(sources, collectors)).isNotEmpty().allMatch(PostingSchools.NAMES::containsKey);
		}
	}

	private static String read(Path file) {
		try {
			return Files.readString(file);
		} catch (IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}
}
