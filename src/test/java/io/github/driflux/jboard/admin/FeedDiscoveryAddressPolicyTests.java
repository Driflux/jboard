package io.github.driflux.jboard.admin;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.driflux.jboard.TestcontainersConfiguration;
import java.util.Map;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class FeedDiscoveryAddressPolicyTests {

	@RegisterExtension
	static WireMockExtension server = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

	@LocalServerPort
	int port;

	@Test
	void productionPolicyRefusesLoopbackAndPrivateAddresses() throws Exception {
		server.stubFor(get("/").willReturn(aResponse().withStatus(200).withBody("<html/>")));
		AdminSession admin = new AdminSession(port).loggedIn();

		for (String target : new String[] { server.baseUrl() + "/", "http://10.0.0.1/", "http://169.254.169.254/latest/meta-data/" }) {
			String error = Jsoup.parse(admin.submit("/admin/sources/new", "form.discover-form", Map.of("url", target)).body())
				.select("#discover-error")
				.text();
			assertThat(error).as(target).startsWith("페이지를 가져오지 못했습니다: blocked address");
		}
		assertThat(server.getAllServeEvents()).isEmpty();
	}

	@Test
	void nonWebSchemesAreRefusedWithoutRequest() throws Exception {
		AdminSession admin = new AdminSession(port).loggedIn();

		String error = Jsoup.parse(admin.submit("/admin/sources/new", "form.discover-form", Map.of("url", "file:///etc/passwd")).body())
			.select("#discover-error")
			.text();

		assertThat(error).isEqualTo("페이지를 가져오지 못했습니다: unsupported scheme: file");
	}

}
