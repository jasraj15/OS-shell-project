import java.util.Scanner;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;

public class Main {

    static File currentDirectory = new File(System.getProperty("user.dir"));

    // Holds parsed command info including any redirection
    static class ParsedCommand {
        List<String> args;
        String stdoutFile; // null if no redirection

        ParsedCommand(List<String> args, String stdoutFile) {
            this.args = args;
            this.stdoutFile = stdoutFile;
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
     * Splits the token list into command args and detects stdout redirection.
     * Handles both ">" and "1>" operators (with or without spaces around them).
     */
    public static ParsedCommand extractRedirection(List<String> tokens) {
        List<String> args = new ArrayList<>();
        String stdoutFile = null;

        for (int i = 0; i < tokens.size(); i++) {
            String token = tokens.get(i);

            // Match ">" or "1>"
            if (token.equals(">") || token.equals("1>")) {
                if (i + 1 < tokens.size()) {
                    stdoutFile = tokens.get(i + 1);
                    i++; // skip the filename token
                }
            } else {
                args.add(token);
            }
        }

        return new ParsedCommand(args, stdoutFile);
    }

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);

        while (true) {
            System.out.print("$ ");

            String input = scanner.nextLine();

            List<String> tokens = parseCommand(input);

            if (tokens.isEmpty()) {
                continue;
            }

            ParsedCommand cmd = extractRedirection(tokens);
            List<String> parsed = cmd.args;
            String stdoutFile = cmd.stdoutFile;

            if (parsed.isEmpty()) {
                continue;
            }

            String commandName = parsed.get(0);

            // Helper: open output stream (file or stdout)
            PrintStream outStream = System.out;
            FileOutputStream fos = null;
            if (stdoutFile != null) {
                fos = new FileOutputStream(stdoutFile);
                outStream = new PrintStream(fos);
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
                        System.err.println("cd: " + directory + ": No such file or directory");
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
                            outStream.println(command + ": not found");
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
                        String[] commandToRun = parsed.toArray(new String[0]);

                        ProcessBuilder pb = new ProcessBuilder(commandToRun);
                        pb.directory(currentDirectory);

                        // stderr always goes to terminal
                        pb.redirectError(ProcessBuilder.Redirect.INHERIT);

                        Process process = pb.start();

                        // Pipe stdout to our outStream (file or terminal)
                        byte[] buf = process.getInputStream().readAllBytes();
                        outStream.write(buf);
                        outStream.flush();

                        process.waitFor();
                    } else {
                        System.err.println(commandName + ": command not found");
                    }
                }
            } finally {
                if (fos != null) {
                    outStream.flush();
                    outStream.close();
                    fos.close();
                }
            }
        }
    }
}