package com.reactnative.ivpusic.imagepicker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import com.facebook.react.bridge.BridgeReactContext;
import com.facebook.react.bridge.JavaOnlyMap;
import com.facebook.react.bridge.PromiseImpl;
import com.facebook.react.bridge.ReadableMap;
import com.facebook.react.bridge.WritableMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
public class ImageCropPickerTest {
    private static final long TIMEOUT_SECONDS = 5;

    @Test
    public void processesGalleryResultsOffCallbackThreadWithEachRequestsOptionsAndPromise() throws Exception {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            BridgeReactContext context = new BridgeReactContext(activity);
            context.onHostResume(activity);
            Uri firstPhoto = Uri.parse("content://gallery/first");
            Uri secondPhoto = Uri.parse("content://gallery/second");
            CountDownLatch firstStarted = new CountDownLatch(1);
            CountDownLatch finishFirst = new CountDownLatch(1);
            AtomicReference<Thread> workerThread = new AtomicReference<>();

            ImageCropPicker picker = new ImageCropPicker(context) {
                @Override
                WritableMap getSelection(Activity activity, Uri uri, boolean isCamera,
                                         ReadableMap options, ResultCollector result) throws Exception {
                    if (uri.equals(firstPhoto)) {
                        workerThread.set(Thread.currentThread());
                        firstStarted.countDown();
                        if (!finishFirst.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("Timed out waiting to finish the first selection");
                        }
                    }
                    return JavaOnlyMap.of("uri", uri.toString(),
                            "quality", options.getDouble("compressImageQuality"));
                }
            };

            SelectionPromise first = new SelectionPromise();
            SelectionPromise second = new SelectionPromise();
            SelectionPromise canceled = new SelectionPromise();
            try {
                deliverPhoto(activity, picker, first, firstPhoto, 0.3);
                assertTrue(firstStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
                assertNotSame(Thread.currentThread(), workerThread.get());

                deliverPhoto(activity, picker, second, secondPhoto, 0.8);
                picker.openPicker(JavaOnlyMap.of(), canceled);
                int requestCode = shadowOf(activity).getNextStartedActivityForResult().requestCode;
                picker.onActivityResult(activity, requestCode, Activity.RESULT_CANCELED, null);
                ExecutionException error = assertThrows(ExecutionException.class, canceled::await);
                assertEquals("E_PICKER_CANCELLED", error.getCause().getMessage());
            } finally {
                finishFirst.countDown();
            }

            assertSelection(first.await(), firstPhoto, 0.3);
            assertSelection(second.await(), secondPhoto, 0.8);
        }
    }

    private static void deliverPhoto(Activity activity, ImageCropPicker picker, SelectionPromise promise,
                                     Uri uri, double quality) {
        picker.openPicker(JavaOnlyMap.of("compressImageQuality", quality), promise);
        int requestCode = shadowOf(activity).getNextStartedActivityForResult().requestCode;
        picker.onActivityResult(activity, requestCode, Activity.RESULT_OK, new Intent().setData(uri));
    }

    private static void assertSelection(ReadableMap selection, Uri uri, double quality) {
        assertEquals(uri.toString(), selection.getString("uri"));
        assertEquals(quality, selection.getDouble("quality"), 0.0);
    }

    private static final class SelectionPromise extends PromiseImpl {
        private final CompletableFuture<ReadableMap> result = new CompletableFuture<>();

        SelectionPromise() {
            super(null, null);
        }

        @Override
        public void resolve(Object value) {
            result.complete((ReadableMap) value);
        }

        @Override
        public void reject(String code, String message) {
            result.completeExceptionally(new IllegalStateException(code));
        }

        ReadableMap await() throws Exception {
            return result.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
    }
}
