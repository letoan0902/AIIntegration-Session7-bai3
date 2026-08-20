package vn.rikkei.crm.rag.service;

import org.springframework.ai.document.Document;
import org.springframework.ai.reader.markdown.MarkdownDocumentReader;
import org.springframework.ai.reader.markdown.config.MarkdownDocumentReaderConfig;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class DocumentIngestionService {

    // chunk 512 token vi mot quy trinh bao hanh day du (dieu kien + xu ly + ngoai le)
    // thuong dai hon 100 token; 512 token du om tron ma khong loang ngu nghia
    private static final int CHUNK_SIZE = 512;

    // overlap 100 token (~20%) de thong tin vat qua ranh gioi cat
    // ton tai nguyen ven o vung dem cua chunk ke tiep, khong bi chat doi vinh vien
    private static final int CHUNK_OVERLAP = 100;

    private final VectorStore vectorStore;

    // constructor injection de bat buoc dependency va de test
    public DocumentIngestionService(VectorStore vectorStore) {
        this.vectorStore = vectorStore;
    }

    public void ingest(Resource resource) {
        // tach theo cau truc markdown de ranh gioi trung voi ranh gioi chu de
        MarkdownDocumentReaderConfig config = MarkdownDocumentReaderConfig.builder()
                .withHorizontalRuleCreateDocument(true)
                .withIncludeBlockquote(true)
                .withIncludeCodeBlock(true)
                .build();

        MarkdownDocumentReader reader = new MarkdownDocumentReader(resource, config);
        List<Document> rawDocs = reader.read();

        // chunk 512 token, overlap 100 token giu ngu nghia tai ranh gioi cat
        TokenTextSplitter splitter = new TokenTextSplitter(CHUNK_SIZE, CHUNK_OVERLAP, 5, 10000, true);
        List<Document> splitDocs = splitter.apply(rawDocs);

        vectorStore.accept(splitDocs);
    }
}
