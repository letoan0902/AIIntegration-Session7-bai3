# Bài 3: Vì sao chatbot không thấy thông tin có trong tài liệu - lỗi chunking

## 1. Hiện tượng và đoạn mã gây lỗi

Chatbot được hỏi về quy trình bảo hành thiết bị - ví dụ "màn hình bị sọc sau 7 ngày mua thì đổi mới hay sửa chữa" - nhưng trả lời rằng tài liệu không đề cập hoặc đưa ra thông tin sai, dù nội dung cụ thể đã được ghi rõ trong tài liệu quy trình bảo hành gốc. Lỗi không nằm ở khả năng suy luận của mô hình ngôn ngữ; mô hình chỉ có thể sinh câu trả lời dựa trên ngữ cảnh được truyền vào, và ngữ cảnh đó đã bị méo ngay từ khâu cắt tài liệu trước khi lưu vào vector store.

Đoạn mã ban đầu gây ra vấn đề:

```java
@Service
public class DocumentIngestionService {
    @Autowired private VectorStore vectorStore;

    public void ingest(Resource resource) {
        MarkdownDocumentReader reader = new MarkdownDocumentReader(resource);
        List<Document> rawDocs = reader.read();

        TokenTextSplitter splitter = new TokenTextSplitter(100, 0, 1, 1000, true);
        List<Document> splitDocs = splitter.apply(rawDocs);

        vectorStore.accept(splitDocs);
    }
}
```

Hai tham số quan trọng nhất của `TokenTextSplitter` ở đây là `chunkSize = 100` và `overlap = 0`. Chính hai con số này tạo ra vấn đề ngữ nghĩa khi ingest tài liệu quy trình dài vào vector store.

---

## 2. Mổ xẻ hai tham số gây mất ngữ nghĩa

**chunkSize = 100 token là quá nhỏ cho tài liệu nghiệp vụ.** Tiếng Việt có xu hướng nhiều âm tiết hơn tiếng Anh nên 100 token chỉ tương đương khoảng 60 đến 75 từ. Trong khi đó, một mục quy trình bảo hành điển hình thường phải bao gồm ít nhất ba phần: điều kiện áp dụng (lỗi gì, trong thời gian bao lâu), hành động xử lý (đổi mới hay sửa chữa), và các ngoại lệ hoặc điều kiện đặc biệt đi kèm. Ba phần này viết đủ ý thường cần 200 đến 400 từ, tức là 300 đến 600 token. Cắt 100 token đồng nghĩa với việc băm nhỏ một quy trình trọn vẹn thành nhiều mảnh vụn, mỗi mảnh chỉ chứa được một phần của ý hoàn chỉnh.

**overlap = 0 khiến thông tin tại ranh giới cắt bị chặt đôi vĩnh viễn.** Khi không có vùng đệm chồng lắp giữa hai chunk liền kề, bất kỳ câu hay cụm thông tin nào nằm vắt qua ranh giới cắt đều bị tách riêng hoàn toàn: nửa đầu thuộc chunk N, nửa sau thuộc chunk N+1, và không có chunk nào giữ nguyên vẹn cả câu.

**Hệ quả kép lên quá trình retrieval:** Khi một mảnh chunk chỉ chứa phần điều kiện mà thiếu phần kết luận, vector embedding của mảnh đó đại diện cho ngữ nghĩa không hoàn chỉnh. Độ tương đồng cosine giữa vector của mảnh nửa ý đó với vector của câu hỏi đầy đủ ý bị kéo xuống thấp hơn ngưỡng lọc Top K. Hoặc nếu mảnh lọt vào ngữ cảnh, mô hình nhận được thông tin cụt nên phán đoán "tài liệu không đề cập" - đây thực ra là grounding hoạt động đúng nhưng trên ngữ cảnh sai mà khâu chunking đã tạo ra.

---

## 3. Hiện tượng tại ranh giới cắt

Giả sử tài liệu bảo hành có đoạn sau:

> Đối với lỗi sọc màn hình phát sinh trong 7 ngày đầu kể từ ngày mua, khách hàng được đổi thiết bị mới cùng model. Từ ngày thứ 8 trở đi, thiết bị được tiếp nhận sửa chữa theo quy trình bảo hành tiêu chuẩn.

Với `chunkSize = 100` và `overlap = 0`, ranh giới cắt có thể rơi chính giữa câu đầu tiên. Kết quả:

```
Chunk N:
  "...Doi voi loi soc man hinh phat sinh trong 7 ngay dau ke tu
   ngay mua, khach hang duoc"
                                   ^--- ranh gioi cat

Chunk N+1:
  "doi thiet bi moi cung model. Tu ngay thu 8 tro di, thiet bi
   duoc tiep nhan sua chua..."
```

Câu hỏi "sọc màn hình sau 7 ngày thì đổi hay sửa" cần cả hai thông tin: điều kiện thời gian (7 ngày) và cách xử lý tương ứng (đổi mới hoặc sửa chữa) phải nằm cùng một chunk. Ở đây, chunk N có điều kiện nhưng thiếu kết luận; chunk N+1 có kết luận nhưng lại bắt đầu bằng "đổi thiết bị mới" mà không có ngữ cảnh dẫn dắt nào. Khi truy hồi, không chunk nào khớp đủ điểm, hoặc nếu cả hai đều lọt vào Top K thì mô hình có thể ghép sai: đọc "đổi thiết bị mới" từ chunk N+1 và hiểu nhầm đây là xử lý cho ca ngoài 7 ngày, dẫn đến câu trả lời sai lệch đúng như hiện tượng ban đầu.

---

## 4. Cấu hình tối ưu cho nghiệp vụ CRM

Thay vì điều chỉnh từng tham số riêng lẻ, cần kết hợp ba thay đổi có liên hệ với nhau.

**chunkSize nên đặt khoảng 512 token (tương đương 350 đến 400 từ).** Kích thước này đủ để ôm trọn một quy trình bảo hành điển hình bao gồm điều kiện, hành động xử lý và ngoại lệ mà không cần cắt giữa chừng. Đồng thời 512 token không quá lớn đến mức trộn lẫn nhiều chủ đề không liên quan vào một chunk - chunk quá to khiến vector embedding bị trung bình hóa giữa nhiều chủ đề, giảm độ sắc nét khi so khớp với câu hỏi cụ thể và phình ngữ cảnh gửi lên mô hình không cần thiết.

**overlap nên đặt khoảng 100 token (khoảng 20 phần trăm so với chunkSize).** Mỗi ranh giới cắt sẽ có vùng đệm 100 token được lặp lại ở đầu chunk kế tiếp. Bất kỳ câu nào bị cắt giữa chừng ở chunk N sẽ xuất hiện nguyên vẹn trong phần đệm của chunk N+1, đảm bảo thông tin vắt qua ranh giới luôn tồn tại đầy đủ ở ít nhất một chunk. Đánh đổi là tốn thêm khoảng 20 phần trăm dung lượng lưu trữ và chi phí embedding, mức chấp nhận được với tài liệu quy mô 10.000 từ.

**Chiến lược bổ sung dành riêng cho Markdown:** Tài liệu quy trình bảo hành thường được tổ chức theo heading rõ ràng, mỗi mục là một chủ đề độc lập. `MarkdownDocumentReader` có thể được cấu hình để tách theo cấu trúc heading trước, biến mỗi mục thành một `Document` riêng kèm metadata tiêu đề, rồi mới áp dụng `TokenTextSplitter` bên trong từng mục. Khi ranh giới cắt trùng với ranh giới chủ đề của tài liệu, nguy cơ mất ngữ nghĩa được loại bỏ từ gốc thay vì phải đền bù bằng overlap.

| Tham số | Cũ | Đề xuất | Lý do |
|---|---|---|---|
| chunkSize | 100 | 512 | Ôm trọn một quy trình bảo hành điển hình |
| overlap | 0 | 100 | Giữ nguyên vẹn thông tin tại ranh giới cắt |
| Tách Markdown | Không cấu hình | Theo heading | Ranh giới cắt trùng ranh giới chủ đề |

---

## 5. Mã nguồn sau khi refactor

```java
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
```
