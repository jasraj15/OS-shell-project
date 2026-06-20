import java.util.Scanner;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;

public class Main {

    static File currentDirectory = new File(System.getProperty("user.dir"));

    static class ParsedCommand {
        List<String> args;
        String stdoutFile; // null if no stdout redirection
        String stderrFile; // null if no stderr redirection

        ParsedCommand(List<String> args, String stdoutFile, String stderrFile) {
            this.args = args;
            this.stdoutFile = stdoutFile;
            this.stderrFile = stderrFile;
        }
    }

    public static List<String> parseCommand(String input) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            if (c == '\'' && !inDoubleQuotes) {
                inSingleQuotes = !inSingleQuotes;
                continue;
            }

            if (c == '"' && !inSingleQuotes) {
                inDoubleQuotes = !inDoubleQuotes;
                continue;
            }

            if (inDoubleQuotes && c == '\\') {
                if (i + 1 < input.length()) {
                    char next = input.charAt(i + 1);
                    if (next == '"' || next == '\\') {
                        current.append(next);
                        i++;
                        continue;
                    } else {
                        current.append('\\');
                        continue;
                    }
                }
            }

            if (!inSingleQuotes && !inDoubleQuotes && c == '\\') {
                if (i + 1 < input.length()) {
                    current.append(input.charAt(i + 1));
                    i++;
                    continue;
                }
            }

            if (Character.isWhitespace(c) && !inSingleQuotes && !inDoubleQuotes) {
                if (current.length() > 0) {
                    parts.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }

        if (current.length() > 0) {
            parts.add(current.toString());
        }

        return parts;
    }

    /**
     * Extracts stdout (> or 1>) and stderr (2>) redirections from the token list.
     * Returns remaining args and the two optional file paths.
     */
    public static ParsedCommand extractRedirection(List<String> tokens) {
        List<String> args = new ArrayList<>();
        String stdoutFile = null;
        String stderrFile = null;

        for (int i = 0; i < tokens.size(); i++) {
            String token = tokens.get(i);

            if ((token.equals(">") || token.equals("1>")) && i + 1 < tokens.size()) {
                stdoutFile = tokens.get(++i);
            } else if (token.equals("2>") && i + 1 < tokens.size()) {
                stderrFile = tokens.get(++i);
            } else {
                args.add(token);
            }
        }

        return new ParsedCommand(args, stdoutFile, stderrFile);
    }

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);

        while (true) {
            System.out.print("$ ");

            String input = scanner.nextLine();

            List<String> tokens = parseCommand(input);
            if (tokens.isEmpty()) continue;

            ParsedCommand cmd = extractRedirection(tokens);
            List<String> parsed = cmd.args;
            String stdoutFile = cmd.stdoutFile;
            String stderrFile = cmd.stderrFile;

            if (parsed.isEmpty()) continue;

            String commandName = parsed.get(0);

            // Set up output streams
            FileOutputStream stdoutFos = null;
            FileOutputStream stderrFos = null;
            PrintStream outStream = System.out;
            PrintStream errStream = System.err;

            if (stdoutFile != null) {
                stdoutFos = new FileOutputStream(stdoutFile);
                outStream = new PrintStream(stdoutFos);
            }
            if (stderrFile != null) {
                stderrFos = new FileOutputStream(stderrFile);
                errStream = new PrintStream(stderrFos);
            }

            try {
                if (commandName.equals("exit")) {
                    break;

                } else if (commandName.equals("cd")) {
                    if (parsed.size() < 2) continue;

                    String directory = parsed.get(1);
                    File targetDirectory;

                    if (directory.equals("~")) {
                        targetDirectory = new File(System.getenv("HOME"));
                    } else if (directory.startsWith("/")) {
                        targetDirectory = new File(directory);
                    } else {
                        targetDirectory = new File(currentDirectory, directory);
                    }

                    targetDirectory = targetDirectory.getCanonicalFile();

                    if (targetDirectory.exists() && targetDirectory.isDirectory()) {
                        currentDirectory = targetDirectory;
                    } else {
                        errStream.println("cd: " + directory + ": No such file or directory");
                    }

                } else if (commandName.equals("pwd")) {
                    outStream.println(currentDirectory.getAbsolutePath());

                } else if (commandName.equals("echo")) {
                    for (int i = 1; i < parsed.size(); i++) {
                        if (i > 1) outStream.print(" ");
                        outStream.print(parsed.get(i));
                    }
                    outStream.println();

                } else if (commandName.equals("type")) {
                    if (parsed.size() < 2) continue;

                    String command = parsed.get(1);

                    if (command.equals("echo") || command.equals("exit")
                            || command.equals("type") || command.equals("pwd")
                            || command.equals("cd")) {
                        outStream.println(command + " is a shell builtin");
                    } else {
                        String path = System.getenv("PATH");
                        String[] directories = path.split(File.pathSeparator);
                        boolean found = false;

                        for (String dirPath : directories) {
                            File file = new File(dirPath, command);
                            if (file.exists() && file.canExecute()) {
                                outStream.println(command + " is " + file.getAbsolutePath());
                                found = true;
                                break;
                            }
                        }

                        if (!found) {
                            errStream.println(command + ": not found");
                        }
                    }

                } else {
                    String path = System.getenv("PATH");
                    String[] directories = path.split(File.pathSeparator);
                    File executable = null;

                    for (String dirPath : directories) {
                        File file = new File(dirPath, commandName);
                        if (file.exists() && file.canExecute()) {
                            executable = file;
                            break;
                        }
                    }

                    if (executable != null) {
                        ProcessBuilder pb = new ProcessBuilder(parsed.toArray(new String[0]));
                        pb.directory(currentDirectory);

                        // Pipe both streams so we can redirect them independently
                        pb.redirectOutput(ProcessBuilder.Redirect.PIPE);
                        pb.redirectError(ProcessBuilder.Redirect.PIPE);

                        Process process = pb.start();

                        // Drain stdout and stderr concurrently to avoid blocking
                        final PrintStream finalOutStream = outStream;
                        final PrintStream finalErrStream = errStream;

                        Thread stdoutThread = new Thread(() -> {
                            try {
                                byte[] buf = process.getInputStream().readAllBytes();
                                finalOutStream.write(buf);
                                finalOutStream.flush();
                            } catch (Exception e) { /* ignore */ }
                        });

                        Thread stderrThread = new Thread(() -> {
                            try {
                                byte[] buf = process.getErrorStream().readAllBytes();
                                finalErrStream.write(buf);
                                finalErrStream.flush();
                            } catch (Exception e) { /* ignore */ }
                        });

                        stdoutThread.start();
                        stderrThread.start();
                        stdoutThread.join();
                        stderrThread.join();

                        process.waitFor();

                    } else {
                        errStream.println(commandName + ": command not found");
                    }
                }

            } finally {
                if (stdoutFos != null) { outStream.flush(); outStream.close(); stdoutFos.close(); }
                if (stderrFos != null) { errStream.flush(); errStream.close(); stderrFos.close(); }
            }
        }
    }
}