package kr.spring;

import org.junit.jupiter.api.Test;
import org.springframework.ai.vectorstore.chroma.autoconfigure.ChromaVectorStoreAutoConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
@ImportAutoConfiguration(exclude = {
		ChromaVectorStoreAutoConfiguration.class
	})
class SpringPageApplicationTests {

	@Test
	void contextLoads() {
	}

}
