package io.github.sainttheana;

/** Interactive demo. No commands are passed to the system shell. */
public class TestMain {
    public static void main(String[] args) throws Exception {
        try (BasicTerminal terminal = new BasicTerminal(new java.io.File(".iosterm-demo.history"))) {
            terminal.setCursorText("root@computer \033[32m~\033[0m# ");
            terminal.setMaxContentSize(5000);
            terminal.setOverrideStandardErr(true);
            terminal.setOverrideStandardOut(true);
            terminal.setOverrideStandardIn(true);
            terminal.process();
            InputDistributor.InputReader handler = new InputDistributor.InputReader() {
                private boolean masked;
                @Override public void read(String text) {
                    if (masked) {
                        masked = false;
                        terminal.enableInputVisibility();
                        terminal.out.println("Hidden input received. 已收到隐藏输入。");
                    } else if ("exit".equals(text)) {
                        InputDistributor.unregister(this);
                        terminal.destroy();
                    } else if ("burst".equals(text)) {
                        for (int i = 1; i <= 10000; i++) terminal.out.println("log-" + i);
                    } else if ("mask".equals(text)) {
                        masked = true;
                        terminal.disableInputVisibility();
                        terminal.out.println("Hidden input ready. 请输入一行测试文字。");
                    } else if ("help".equals(text)) {
                        terminal.out.println("burst 刷屏  mask 隐藏下一行  exit 退出");
                        terminal.out.println("Ctrl+B 浏览  PgUp/PgDn 翻页  Ctrl+F 冻结  Esc 返回");
                    }
                }
            };
            InputDistributor.registerHighPriority(handler);
            try {
                terminal.out.println("IOSTerm-X demo | help | burst | mask | exit");
                InputDistributor distributor = new InputDistributor(terminal.getInputStream());
                distributor.start();
                distributor.join();
            } finally {
                InputDistributor.unregister(handler);
            }
            if (terminal.getLastFailure() != null) throw terminal.getLastFailure();
        }
    }
}
