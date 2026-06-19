import java.util.Scanner;
import java.io.File;

public class Main {
    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);

        while (true) {
            System.out.print("$ ");

            String input = scanner.nextLine();

            if (input.equals("exit")) {
                break;

            } else if (input.equals("pwd")) {
                System.out.println(System.getProperty("user.dir"));

            } else if (input.startsWith("echo ")) {
                System.out.println(input.substring(5));

            } else if (input.startsWith("type ")) {

                String command = input.substring(5);

                if (command.equals("echo")
                        || command.equals("exit")
                        || command.equals("type")
                        || command.equals("pwd")) {

                    System.out.println(command + " is a shell builtin");

                } else {

                    String path = System.getenv("PATH");
                    String[] directories = path.split(File.pathSeparator);

                    boolean found = false;

                    for (String dir : directories) {
                        File file = new File(dir, command);

                        if (file.exists() && file.canExecute()) {
                            System.out.println(command + " is " + file.getAbsolutePath());
                            found = true;
                            break;
                        }
                    }

                    if (!found) {
                        System.out.println(command + ": not found");
                    }
                }

            } else {

                String[] parts = input.split(" ");
                String command = parts[0];

                String path = System.getenv("PATH");
                String[] directories = path.split(File.pathSeparator);

                File executable = null;

                for (String dir : directories) {
                    File file = new File(dir, command);

                    if (file.exists() && file.canExecute()) {
                        executable = file;
                        break;
                    }
                }

                if (executable != null) {

                    String[] commandToRun = new String[parts.length];
                    commandToRun[0] = command;

                    for (int i = 1; i < parts.length; i++) {
                        commandToRun[i] = parts[i];
                    }

                    Process process = Runtime.getRuntime().exec(
                        commandToRun,
                        null,
                        executable.getParentFile()
                    );

                    process.getInputStream().transferTo(System.out);
                    process.getErrorStream().transferTo(System.err);

                    process.waitFor();

                } else {
                    System.out.println(command + ": command not found");
                }
            }
        }
    }
}