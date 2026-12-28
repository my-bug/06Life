/* SPDX-License-Identifier: Apache-2.0 */
package android.content;
import java.io.File;
public final class Context {
    private final File directory;
    public Context(File directory){this.directory=directory;}
    public File getFilesDir(){return directory;}
}
