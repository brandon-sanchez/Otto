package otto.aws;

import java.util.List;

import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Error;

import otto.traces.TraceObjects;

/**
 * Traces in their own S3 bucket. The bucket is not versioned, so
 * deleting a key removes the object for good.
 */
public class S3TraceObjects implements TraceObjects {

    private final S3Client s3;
    private final String bucket;

    /** Stores traces as objects in {@code bucket}. */
    public S3TraceObjects(S3Client s3, String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
    }

    @Override
    public void put(String key, byte[] bytes) {
        s3.putObject(PutObjectRequest.builder()
                        .bucket(bucket)
                        .key(key)
                        .contentType("application/json")
                        .build(),
                RequestBody.fromBytes(bytes));
    }

    /**
     * {@inheritDoc}
     *
     * @throws IllegalStateException when S3 refused to delete an object;
     *         calling again deletes what is left
     */
    @Override
    public void deleteAll(String prefix) {
        String continuation = null;
        do {
            ListObjectsV2Response page = s3.listObjectsV2(ListObjectsV2Request.builder()
                    .bucket(bucket)
                    .prefix(prefix)
                    .continuationToken(continuation)
                    .build());
            List<ObjectIdentifier> objects = page.contents().stream()
                    .map(object -> ObjectIdentifier.builder().key(object.key()).build())
                    .toList();
            if (!objects.isEmpty()) {
                delete(prefix, objects);
            }
            continuation = page.nextContinuationToken();
        } while (continuation != null);
    }

    private void delete(String prefix, List<ObjectIdentifier> objects) {
        DeleteObjectsResponse response = s3.deleteObjects(DeleteObjectsRequest.builder()
                .bucket(bucket)
                .delete(Delete.builder().objects(objects).quiet(true).build())
                .build());
        if (!response.errors().isEmpty()) {
            S3Error first = response.errors().getFirst();
            throw new IllegalStateException("Could not delete every trace under " + prefix + ": "
                    + response.errors().size() + " refused, the first " + first.key() + " ("
                    + first.code() + ")");
        }
    }
}
